package cx.exc.daash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LauncherElfTest {

    /** Build a minimal synthetic ELF32 or ELF64 image with configurable tables for testing. */
    private fun buildElf(
        elf64: Boolean = true,
        pie: Boolean = false,
        dynsyms: List<Triple<String, Long, Long>> = emptyList(),
        symtabs: List<Triple<String, Long, Long>> = emptyList(),
        includeSections: Boolean = true,
        useGnuHash: Boolean = false,
    ): ByteArray {
        val loadVa = if (pie) 0L else 0x00400000L
        val buf = ByteArray(16 * 4096)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)

        fun writeStrTab(off: Int, names: List<String>): Pair<Int, Map<String, Int>> {
            val map = LinkedHashMap<String, Int>()
            var pos = off
            buf[pos++] = 0
            for (n in names) {
                map[n] = pos - off
                val bytes = n.toByteArray(Charsets.ISO_8859_1)
                bytes.copyInto(buf, pos)
                pos += bytes.size
                buf[pos++] = 0
            }
            return (pos - off) to map
        }

        fun writeSymTab(off: Int, syms: List<Triple<String, Long, Long>>, strIdx: Map<String, Int>): Int {
            val entSize = if (elf64) 24 else 16
            // Entry 0 is always STN_UNDEF.
            var pos = off + entSize
            for ((name, value, size) in syms) {
                val shndx: Short = if (value == 0L) 0 else 1
                if (elf64) {
                    bb.putInt(pos, strIdx[name] ?: 0)
                    buf[pos + 4] = 0x11 // STB_GLOBAL | STT_OBJECT
                    bb.putShort(pos + 6, shndx)
                    bb.putLong(pos + 8, value)
                    bb.putLong(pos + 16, size)
                } else {
                    bb.putInt(pos, strIdx[name] ?: 0)
                    bb.putInt(pos + 4, value.toInt())
                    bb.putInt(pos + 8, size.toInt())
                    buf[pos + 12] = 0x11
                    bb.putShort(pos + 14, shndx)
                }
                pos += entSize
            }
            return pos - off
        }

        val dynSymOff = 0x1000
        val dynStrOff = 0x2000
        val (dynStrSize, dynStrIdx) = writeStrTab(dynStrOff, dynsyms.map { it.first })
        val dynSymSize = writeSymTab(dynSymOff, dynsyms, dynStrIdx)
        val dynSymCount = dynsyms.size + 1

        val hashOff = 0x3000
        if (!useGnuHash) {
            bb.putInt(hashOff, 1) // nbucket
            bb.putInt(hashOff + 4, dynSymCount) // nchain
        } else {
            // DT_GNU_HASH: nbuckets=1, symoffset=1, bloom_size=1, bloom_shift=0
            val wordSize = if (elf64) 8 else 4
            bb.putInt(hashOff, 1)
            bb.putInt(hashOff + 4, 1)
            bb.putInt(hashOff + 8, 1)
            bb.putInt(hashOff + 12, 0)
            val bucketsOff = hashOff + 16 + wordSize
            bb.putInt(bucketsOff, if (dynsyms.isEmpty()) 0 else 1)
            val chainsOff = bucketsOff + 4
            for (i in dynsyms.indices) {
                val isLast = i == dynsyms.lastIndex
                bb.putInt(chainsOff + i * 4, if (isLast) 0x12345679 else 0x12345678)
            }
        }

        val dynOff = 0x4000
        val dynStep = if (elf64) 16 else 8
        var dp = dynOff
        fun addDyn(tag: Long, value: Long) {
            if (elf64) {
                bb.putLong(dp, tag); bb.putLong(dp + 8, value)
            } else {
                bb.putInt(dp, tag.toInt()); bb.putInt(dp + 4, value.toInt())
            }
            dp += dynStep
        }
        addDyn(6L, loadVa + dynSymOff) // DT_SYMTAB
        addDyn(5L, loadVa + dynStrOff) // DT_STRTAB
        addDyn(10L, dynStrSize.toLong()) // DT_STRSZ
        addDyn(11L, if (elf64) 24L else 16L) // DT_SYMENT
        if (!useGnuHash) addDyn(4L, loadVa + hashOff) // DT_HASH
        else addDyn(0x6ffffef5L, loadVa + hashOff) // DT_GNU_HASH
        addDyn(0L, 0L) // DT_NULL
        val dynSize = dp - dynOff

        val symTabOff = 0x5000
        val strTabOff = 0x6000
        val (strTabSize, strTabIdx) = writeStrTab(strTabOff, symtabs.map { it.first })
        val symTabSize = writeSymTab(symTabOff, symtabs, strTabIdx)

        // Program headers right after ELF header.
        val phOff = if (elf64) 64 else 52
        val phEntSize = if (elf64) 56 else 32
        fun writePhdr(idx: Int, type: Int, offset: Long, vaddr: Long, filesz: Long) {
            val p = phOff + idx * phEntSize
            if (elf64) {
                bb.putInt(p, type)
                bb.putInt(p + 4, 5)
                bb.putLong(p + 8, offset)
                bb.putLong(p + 16, vaddr)
                bb.putLong(p + 24, vaddr)
                bb.putLong(p + 32, filesz)
                bb.putLong(p + 40, filesz)
                bb.putLong(p + 48, 0x1000)
            } else {
                bb.putInt(p, type)
                bb.putInt(p + 4, offset.toInt())
                bb.putInt(p + 8, vaddr.toInt())
                bb.putInt(p + 12, vaddr.toInt())
                bb.putInt(p + 16, filesz.toInt())
                bb.putInt(p + 20, filesz.toInt())
                bb.putInt(p + 24, 5)
                bb.putInt(p + 28, 0x1000)
            }
        }
        writePhdr(0, 1, 0L, loadVa, buf.size.toLong()) // PT_LOAD
        writePhdr(1, 2, dynOff.toLong(), loadVa + dynOff, dynSize.toLong()) // PT_DYNAMIC

        // Section headers at 0x8000 (optional).
        val shOff = if (includeSections) 0x8000 else 0
        val shEntSize = if (elf64) 64 else 40
        var shNum = 0
        if (includeSections) {
            fun writeShdr(idx: Int, type: Int, offset: Long, size: Long, link: Int, entsize: Int) {
                val p = shOff + idx * shEntSize
                if (elf64) {
                    bb.putInt(p + 4, type)
                    bb.putLong(p + 24, offset)
                    bb.putLong(p + 32, size)
                    bb.putInt(p + 40, link)
                    bb.putLong(p + 56, entsize.toLong())
                } else {
                    bb.putInt(p + 4, type)
                    bb.putInt(p + 16, offset.toInt())
                    bb.putInt(p + 20, size.toInt())
                    bb.putInt(p + 24, link)
                    bb.putInt(p + 36, entsize)
                }
            }
            // 0=NULL, 1=.dynstr, 2=.dynsym, 3=.strtab, 4=.symtab
            shNum = 5
            writeShdr(1, 3, dynStrOff.toLong(), dynStrSize.toLong(), 0, 0)
            writeShdr(2, 11, dynSymOff.toLong(), dynSymSize.toLong(), 1, if (elf64) 24 else 16)
            writeShdr(3, 3, strTabOff.toLong(), strTabSize.toLong(), 0, 0)
            writeShdr(4, 2, symTabOff.toLong(), symTabSize.toLong(), 3, if (elf64) 24 else 16)
        }

        // ELF header.
        buf[0] = 0x7F; buf[1] = 'E'.code.toByte(); buf[2] = 'L'.code.toByte(); buf[3] = 'F'.code.toByte()
        buf[4] = if (elf64) 2 else 1
        buf[5] = 1 // little-endian
        buf[6] = 1
        bb.putShort(16, if (pie) 3 else 2)
        if (elf64) {
            bb.putLong(32, phOff.toLong())
            bb.putLong(40, shOff.toLong())
            bb.putShort(54, phEntSize.toShort())
            bb.putShort(56, 2)
            bb.putShort(58, shEntSize.toShort())
            bb.putShort(60, shNum.toShort())
        } else {
            bb.putInt(28, phOff)
            bb.putInt(32, shOff)
            bb.putShort(42, phEntSize.toShort())
            bb.putShort(44, 2)
            bb.putShort(46, shEntSize.toShort())
            bb.putShort(48, shNum.toShort())
        }
        return buf
    }

    private fun readerFor(img: ByteArray): (Long, Int) -> ByteArray? = { off, len ->
        if (off < 0 || off >= img.size) null
        else img.copyOfRange(off.toInt(), minOf(img.size, (off + len).toInt()))
    }

    @Test fun findsElf64SymbolInDynsymAndSymtab() {
        val img = buildElf(
            elf64 = true,
            dynsyms = listOf(Triple("other_sym", 0x07ea0000L, 16L), Triple("Update_pro_receive_buf", 0x07eac1a8L, 264L)),
            symtabs = listOf(Triple("static_only_buf", 0x07eb1234L, 128L)),
        )
        val dyn = LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(img))
        assertEquals(LauncherElf.Symbol("Update_pro_receive_buf", 0x07eac1a8L, 264L, "dynsym"), dyn)

        val sym = LauncherElf.findSymbol(listOf("static_only_buf"), read = readerFor(img))
        assertEquals(LauncherElf.Symbol("static_only_buf", 0x07eb1234L, 128L, "symtab"), sym)
    }

    @Test fun fallsBackToPtDynamicWithSysvAndGnuHashWhenSectionsStripped() {
        for (gnu in listOf(false, true)) {
            val img = buildElf(
                elf64 = true,
                dynsyms = listOf(Triple("foo", 0x07ea0010L, 8L), Triple("Update_pro_receive_buf", 0x08012340L, 264L)),
                includeSections = false,
                useGnuHash = gnu,
            )
            val found = LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(img))
            assertEquals("useGnuHash=$gnu", LauncherElf.Symbol("Update_pro_receive_buf", 0x08012340L, 264L, "dynamic"), found)
        }
    }

    @Test fun appliesPieLoadBiasFromMapsAndRejectsMissingMaps() {
        val img = buildElf(
            elf64 = true,
            pie = true,
            dynsyms = listOf(Triple("Update_pro_receive_buf", 0x0012c1a8L, 264L)),
        )
        val maps = """
            55a0000000-55a0200000 r-xp 00000000 b3:06 1021 /usr/bin/Launcher
            55a0200000-55a0210000 rw-p 001f0000 b3:06 1021 /usr/bin/Launcher
        """.trimIndent()
        val found = LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), maps = maps, read = readerFor(img))
        assertEquals(0x55a012c1a8L, found?.va)

        assertNull("PIE without maps cannot be based", LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), maps = null, read = readerFor(img)))
    }

    @Test fun supportsElf32NonPieAndPie() {
        val nonPie = buildElf(
            elf64 = false,
            pie = false,
            dynsyms = listOf(Triple("Update_pro_receive_buf", 0x0054a100L, 264L)),
        )
        assertEquals(0x0054a100L, LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(nonPie))?.va)

        val pie = buildElf(
            elf64 = false,
            pie = true,
            dynsyms = listOf(Triple("Update_pro_receive_buf", 0x00084100L, 264L)),
            includeSections = false,
            useGnuHash = true,
        )
        val maps = "b6000000-b6090000 r-xp 00000000 b3:06 42 /usr/bin/Launcher"
        assertEquals(0xb6084100L, LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), maps = maps, read = readerFor(pie))?.va)
    }

    @Test fun rejectsUndefinedCorruptAndNonElfInputs() {
        val undef = buildElf(dynsyms = listOf(Triple("Update_pro_receive_buf", 0L, 0L)))
        assertNull(LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(undef)))
        assertNull(LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(ByteArray(128))))
        assertNull(LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = { _, _ -> null }))

        // Special section indices (SHN_ABS = 0xfff1, SHN_COMMON = 0xfff2) must not be treated as runtime VAs.
        val special = buildElf(dynsyms = listOf(Triple("Update_pro_receive_buf", 0x07eac1a8L, 264L)))
        ByteBuffer.wrap(special).order(ByteOrder.LITTLE_ENDIAN).putShort(0x1000 + 24 + 6, 0xfff2.toShort())
        assertNull(LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(special)))

        // Overflowing section offset must not throw and should fall back cleanly to PT_DYNAMIC.
        val overflowSh = buildElf(dynsyms = listOf(Triple("Update_pro_receive_buf", 0x07eac1a8L, 264L)))
        ByteBuffer.wrap(overflowSh).order(ByteOrder.LITTLE_ENDIAN).putLong(40, Long.MAX_VALUE - 4)
        assertEquals("dynamic", LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(overflowSh))?.source)

        // Overflowing both program and section offsets must fail cleanly without throwing.
        ByteBuffer.wrap(overflowSh).order(ByteOrder.LITTLE_ENDIAN).putLong(32, Long.MAX_VALUE - 4)
        assertNull(LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), read = readerFor(overflowSh)))
    }

    @Test fun computesPieBiasForPageRoundedSegmentAndDeletedPath() {
        val img = buildElf(
            elf64 = true,
            pie = true,
            dynsyms = listOf(Triple("Update_pro_receive_buf", 0x000221a8L, 264L)),
        )
        // Rewrite PT_LOAD[0] to start at unaligned p_offset=0x1234, p_vaddr=0x11234 (congruent mod 4096).
        val bb = ByteBuffer.wrap(img).order(ByteOrder.LITTLE_ENDIAN)
        bb.putLong(64 + 8, 0x1234L)
        bb.putLong(64 + 16, 0x11234L)
        bb.putLong(64 + 24, 0x11234L)
        bb.putLong(64 + 32, 0x8000L)
        // Linux maps it page-rounded: mapOff=0x1000, mapStart=loadBias+0x11000 (loadBias=0x55a0000000).
        val maps = "55a0011000-55a001a000 r-xp 00001000 b3:06 1021 /usr/bin/Launcher (deleted)"
        val found = LauncherElf.findSymbol(listOf("Update_pro_receive_buf"), maps = maps, read = readerFor(img))
        assertEquals(0x55a00221a8L, found?.va)
    }

    @Test fun skipsRedundantPtDynamicWhenDynsymAlreadyScanned() {
        val img = buildElf(
            elf64 = true,
            dynsyms = listOf(Triple("other_sym", 0x07ea0000L, 16L)),
            symtabs = listOf(Triple("another_sym", 0x07ea0100L, 16L)),
            includeSections = true,
        )
        val reads = ArrayList<Pair<Long, Int>>()
        val result = LauncherElf.findSymbol(listOf("Missing_symbol")) { off, len ->
            reads += off to len
            readerFor(img)(off, len)
        }
        assertNull(result)
        // Should not touch PT_DYNAMIC (0x4000) or hash table (0x3000) after .dynsym was already scanned.
        assertTrue("unexpected PT_DYNAMIC read: $reads", reads.none { (off, _) -> off in 0x3000L..0x4fffL })
    }

    @Test fun resolvesRealLauncherBinInUnder64KbOfReads() {
        val candidates = listOf(File("Launcher.bin"), File("../Launcher.bin"))
        val bin = candidates.firstOrNull { it.isFile && it.length() > 1_000_000L }
        Assume.assumeTrue("Launcher.bin not present in workspace", bin != null)

        var totalBytesRead = 0L
        var readCalls = 0
        RandomAccessFile(bin!!, "r").use { raf ->
            fun readRange(off: Long, len: Int): ByteArray? {
                if (off < 0 || off >= raf.length()) return null
                readCalls++
                val n = minOf(len.toLong(), raf.length() - off).toInt()
                val out = ByteArray(n)
                raf.seek(off)
                raf.readFully(out)
                totalBytesRead += n
                return out
            }

            val sym = LauncherElf.findSymbol(listOf(BikeCluster.FRAME_SYMBOL), read = ::readRange)
            assertNotNull(sym)
            assertEquals(BikeCluster.FRAME_VA, sym!!.va)
            assertEquals(264L, sym.size)
            assertEquals("dynsym", sym.source)
            assertTrue("expected < 64 KB read, got $totalBytesRead B in $readCalls calls", totalBytesRead < 64 * 1024)

            // Also verify the stripped-section PT_DYNAMIC fallback against the real Launcher.bin.
            val dynSym = LauncherElf.findSymbol(listOf(BikeCluster.FRAME_SYMBOL)) { off, len ->
                val b = readRange(off, len) ?: return@findSymbol null
                if (off == 0L && b.size >= 64) {
                    // Zero e_shoff and e_shnum to simulate a section-stripped binary.
                    val copy = b.copyOf()
                    for (i in 40..47) copy[i] = 0
                    copy[60] = 0; copy[61] = 0
                    copy
                } else b
            }
            assertNotNull(dynSym)
            assertEquals(BikeCluster.FRAME_VA, dynSym!!.va)
            assertEquals("dynamic", dynSym.source)
        }
    }
}
