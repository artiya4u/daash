// SPDX-License-Identifier: AGPL-3.0-or-later
// Part of DAASH, a modified version of RideScreen AA and OpenCfMoto. Free software under the GNU AGPL v3 or later.
package cx.exc.daash

/**
 * Pure, read-only ELF32/ELF64 symbol resolver for a head unit's `Launcher` binary.
 *
 * Reads only the small header and symbol-table ranges it needs via a caller-supplied [read] callback
 * (typically page-aligned `dd` slices of `/proc/<pid>/exe` over telnet), so a 128 MB Qt binary can be
 * resolved in ~48 KB without transferring the executable or relying on `nm`/`readelf` on the dash.
 *
 * Lookup order:
 *  1. Section headers → `SHT_DYNSYM` (survives `strip`, smallest read)
 *  2. Section headers → `SHT_SYMTAB` (catches non-exported globals when unstripped)
 *  3. Program headers → `PT_DYNAMIC` (`DT_SYMTAB`/`DT_STRTAB` + `DT_HASH` or `DT_GNU_HASH`, works even
 *     when section headers are stripped)
 *
 * For non-PIE binaries (`ET_EXEC`), the symbol's `st_value` is its runtime address directly. For PIE
 * binaries (`ET_DYN`), the runtime load bias is computed from `/proc/<pid>/maps`.
 */
internal object LauncherElf {
    data class Symbol(val name: String, val va: Long, val size: Long, val source: String)

    private const val HEADER_READ = 4096
    private const val COALESCE_GAP = 16 * 1024L
    private const val COALESCE_MAX = 256 * 1024
    private const val MAX_TABLE_BYTES = 2 * 1024 * 1024
    private const val MAX_HEADERS = 256
    private const val MAX_HEADER_ENTSIZE = 256
    private const val MAX_HASH_SYMS = 200_000L
    private const val SHN_LORESERVE = 0xFF00

    private const val ELF_CLASS_32 = 1
    private const val ELF_CLASS_64 = 2
    private const val ELF_DATA_LSB = 1
    private const val ET_EXEC = 2
    private const val ET_DYN = 3

    private const val PT_LOAD = 1
    private const val PT_DYNAMIC = 2

    private const val SHT_SYMTAB = 2
    private const val SHT_STRTAB = 3
    private const val SHT_DYNSYM = 11

    private const val DT_NULL = 0L
    private const val DT_HASH = 4L
    private const val DT_STRTAB = 5L
    private const val DT_SYMTAB = 6L
    private const val DT_STRSZ = 10L
    private const val DT_SYMENT = 11L
    private const val DT_GNU_HASH = 0x6ffffef5L

    private data class LoadSeg(val offset: Long, val vaddr: Long, val filesz: Long)
    private data class DynSeg(val offset: Long, val filesz: Long)
    private data class Section(val type: Int, val offset: Long, val size: Long, val link: Int, val entsize: Int)

    /**
     * Find the first matching symbol in [names] (in preference order) and return its runtime virtual
     * address. Returns null if the binary isn't a valid little-endian ELF32/ELF64, none of [names]
     * are present, or a PIE binary lacks a matching [exeName] mapping in [maps].
     */
    fun findSymbol(
        names: List<String>,
        maps: String? = null,
        exeName: String = "Launcher",
        read: (offset: Long, length: Int) -> ByteArray?,
    ): Symbol? {
        if (names.isEmpty()) return null
        val want = names.toSet()

        val head = read(0L, HEADER_READ) ?: return null
        if (head.size < 52) return null
        if (head[0] != 0x7F.toByte() || head[1] != 'E'.code.toByte() ||
            head[2] != 'L'.code.toByte() || head[3] != 'F'.code.toByte()
        ) return null
        val elf64 = when (head[4].toInt() and 0xFF) {
            ELF_CLASS_64 -> true
            ELF_CLASS_32 -> false
            else -> return null
        }
        if (elf64 && head.size < 64) return null
        if ((head[5].toInt() and 0xFF) != ELF_DATA_LSB) return null

        val eType = u16(head, 16)
        if (eType != ET_EXEC && eType != ET_DYN) return null

        val phOff = if (elf64) u64(head, 32) else u32(head, 28)
        val shOff = if (elf64) u64(head, 40) else u32(head, 32)
        val phEntSize = u16(head, if (elf64) 54 else 42)
        val phNum = u16(head, if (elf64) 56 else 44)
        val shEntSize = u16(head, if (elf64) 58 else 46)
        val shNum = u16(head, if (elf64) 60 else 48)

        fun slice(off: Long, len: Int): ByteArray? {
            if (off < 0 || len <= 0 || len > MAX_TABLE_BYTES || off > Long.MAX_VALUE - len) return null
            if (off + len <= head.size) return head.copyOfRange(off.toInt(), (off + len).toInt())
            return read(off, len)
        }

        val loads = ArrayList<LoadSeg>()
        var dynamic: DynSeg? = null
        val minPhSize = if (elf64) 56 else 32
        if (phOff > 0 && phNum in 1..MAX_HEADERS && phEntSize in minPhSize..MAX_HEADER_ENTSIZE) {
            val phBytes = slice(phOff, phNum * phEntSize)
            if (phBytes != null && phBytes.size >= phNum * phEntSize) {
                for (i in 0 until phNum) {
                    val base = i * phEntSize
                    val pType = u32(phBytes, base).toInt()
                    val pOff = if (elf64) u64(phBytes, base + 8) else u32(phBytes, base + 4)
                    val pVa = if (elf64) u64(phBytes, base + 16) else u32(phBytes, base + 8)
                    val pFileSz = if (elf64) u64(phBytes, base + 32) else u32(phBytes, base + 16)
                    when (pType) {
                        PT_LOAD -> if (pOff >= 0 && pFileSz > 0) loads += LoadSeg(pOff, pVa, pFileSz)
                        PT_DYNAMIC -> if (pOff >= 0 && pFileSz > 0) dynamic = DynSeg(pOff, pFileSz)
                    }
                }
            }
        }

        val loadBias = when (eType) {
            ET_EXEC -> 0L
            ET_DYN -> computePieBias(maps, exeName, loads) ?: return null
            else -> return null
        }

        // 1 & 2. Section headers: .dynsym first (small, survives strip), then .symtab (unstripped fallback).
        var scannedDynsym = false
        val minShSize = if (elf64) 64 else 40
        val minSymEnt = if (elf64) 24 else 16
        if (shOff > 0 && shNum in 1..MAX_HEADERS && shEntSize in minShSize..MAX_HEADER_ENTSIZE) {
            val shBytes = slice(shOff, shNum * shEntSize)
            if (shBytes != null && shBytes.size >= shNum * shEntSize) {
                val secs = (0 until shNum).map { i ->
                    val b = i * shEntSize
                    Section(
                        type = u32(shBytes, b + 4).toInt(),
                        offset = if (elf64) u64(shBytes, b + 24) else u32(shBytes, b + 16),
                        size = if (elf64) u64(shBytes, b + 32) else u32(shBytes, b + 20),
                        link = u32(shBytes, b + if (elf64) 40 else 24).toInt(),
                        entsize = (if (elf64) u64(shBytes, b + 56) else u32(shBytes, b + 36)).toInt(),
                    )
                }
                for ((secType, label) in listOf(SHT_DYNSYM to "dynsym", SHT_SYMTAB to "symtab")) {
                    val symSec = secs.firstOrNull { it.type == secType } ?: continue
                    val strSec = secs.getOrNull(symSec.link)?.takeIf { it.type == SHT_STRTAB } ?: continue
                    val entSize = symSec.entsize.takeIf { it in minSymEnt..MAX_HEADER_ENTSIZE } ?: minSymEnt
                    val (symBytes, strBytes) = readPair(symSec.offset, symSec.size, strSec.offset, strSec.size, ::slice) ?: continue
                    if (secType == SHT_DYNSYM) scannedDynsym = true
                    scanSymbols(symBytes, strBytes, entSize, elf64, names, want, loadBias, label)?.let { return it }
                }
            }
        }

        // 3. Program-header fallback when section headers are stripped or .dynsym wasn't scanned.
        if (scannedDynsym) return null
        val dyn = dynamic ?: return null
        if (dyn.filesz <= 0 || dyn.filesz > MAX_TABLE_BYTES) return null
        val dynBytes = slice(dyn.offset, dyn.filesz.toInt()) ?: return null
        return findViaDynamic(dynBytes, elf64, loads, names, want, loadBias, ::slice)
    }

    private fun findViaDynamic(
        dynBytes: ByteArray,
        elf64: Boolean,
        loads: List<LoadSeg>,
        names: List<String>,
        want: Set<String>,
        loadBias: Long,
        slice: (Long, Int) -> ByteArray?,
    ): Symbol? {
        val step = if (elf64) 16 else 8
        var symtabVa = -1L
        var strtabVa = -1L
        var strsz = -1L
        var syment = if (elf64) 24 else 16
        var hashVa = -1L
        var gnuHashVa = -1L

        var off = 0
        while (off + step <= dynBytes.size) {
            val tag = if (elf64) u64(dynBytes, off) else u32(dynBytes, off)
            val value = if (elf64) u64(dynBytes, off + 8) else u32(dynBytes, off + 4)
            if (tag == DT_NULL) break
            when (tag) {
                DT_SYMTAB -> symtabVa = value
                DT_STRTAB -> strtabVa = value
                DT_STRSZ -> strsz = value
                DT_SYMENT -> if (value in 16..64) syment = value.toInt()
                DT_HASH -> hashVa = value
                DT_GNU_HASH -> gnuHashVa = value
            }
            off += step
        }
        if (symtabVa < 0 || strtabVa < 0 || strsz <= 0 || strsz > MAX_TABLE_BYTES) return null
        val symOff = vaToFileOffset(symtabVa, loads) ?: return null
        val strOff = vaToFileOffset(strtabVa, loads) ?: return null

        val symCount = symCountFromSysvHash(hashVa, loads, slice)
            ?: symCountFromGnuHash(gnuHashVa, elf64, loads, slice)
            ?: ((strOff - symOff) / syment).takeIf { it in 1..(MAX_TABLE_BYTES / syment) }
            ?: return null
        val symSize = symCount * syment
        val (symBytes, strBytes) = readPair(symOff, symSize, strOff, strsz, slice) ?: return null
        return scanSymbols(symBytes, strBytes, syment, elf64, names, want, loadBias, "dynamic")
    }

    private fun symCountFromSysvHash(hashVa: Long, loads: List<LoadSeg>, slice: (Long, Int) -> ByteArray?): Long? {
        if (hashVa < 0) return null
        val off = vaToFileOffset(hashVa, loads) ?: return null
        val b = slice(off, 8) ?: return null
        if (b.size < 8) return null
        val nchain = u32(b, 4)
        return nchain.takeIf { it in 1..MAX_HASH_SYMS }
    }

    private fun symCountFromGnuHash(
        gnuHashVa: Long,
        elf64: Boolean,
        loads: List<LoadSeg>,
        slice: (Long, Int) -> ByteArray?,
    ): Long? {
        if (gnuHashVa < 0) return null
        val off = vaToFileOffset(gnuHashVa, loads) ?: return null
        val hdr = slice(off, 16) ?: return null
        if (hdr.size < 16) return null
        val nbuckets = u32(hdr, 0).toInt()
        val symoffset = u32(hdr, 4)
        val bloomSize = u32(hdr, 8).toInt()
        if (nbuckets !in 1..65_536 || bloomSize !in 1..65_536 || symoffset !in 1..MAX_HASH_SYMS) return null

        val wordSize = if (elf64) 8 else 4
        val bucketsOff = off + 16L + bloomSize.toLong() * wordSize
        val bucketsBytes = slice(bucketsOff, nbuckets * 4) ?: return null
        if (bucketsBytes.size < nbuckets * 4) return null

        var maxSym = 0L
        for (i in 0 until nbuckets) {
            val v = u32(bucketsBytes, i * 4)
            if (v > maxSym) maxSym = v
        }
        if (maxSym > MAX_HASH_SYMS) return null
        if (maxSym < symoffset) return symoffset

        // Walk the last hash chain until bit 0 (end-of-chain sentinel) is set.
        val chainStartOff = bucketsOff + nbuckets.toLong() * 4 + (maxSym - symoffset) * 4
        val chainChunk = slice(chainStartOff, 4096) ?: return null
        var idx = 0
        while (idx + 4 <= chainChunk.size) {
            val word = u32(chainChunk, idx)
            if ((word and 1L) != 0L) return (maxSym + (idx / 4) + 1).takeIf { it <= MAX_HASH_SYMS }
            idx += 4
        }
        return null
    }

    /** Coalesce two nearby file reads (e.g. `.dynsym` + `.dynstr`) into one read when close. */
    private fun readPair(
        offA: Long,
        sizeA: Long,
        offB: Long,
        sizeB: Long,
        slice: (Long, Int) -> ByteArray?,
    ): Pair<ByteArray, ByteArray>? {
        if (offA < 0 || offB < 0 || sizeA <= 0 || sizeB <= 0 ||
            sizeA > MAX_TABLE_BYTES || sizeB > MAX_TABLE_BYTES ||
            offA > Long.MAX_VALUE - sizeA || offB > Long.MAX_VALUE - sizeB
        ) return null
        val endA = offA + sizeA
        val endB = offB + sizeB
        val lo = minOf(offA, offB)
        val hi = maxOf(endA, endB)
        val gap = maxOf(offA - endB, offB - endA)
        if (gap <= COALESCE_GAP && hi - lo <= COALESCE_MAX) {
            val merged = slice(lo, (hi - lo).toInt()) ?: return null
            if (merged.size < (hi - lo).toInt()) return null
            val a = merged.copyOfRange((offA - lo).toInt(), (endA - lo).toInt())
            val b = merged.copyOfRange((offB - lo).toInt(), (endB - lo).toInt())
            return a to b
        }
        val a = slice(offA, sizeA.toInt())?.takeIf { it.size >= sizeA.toInt() } ?: return null
        val b = slice(offB, sizeB.toInt())?.takeIf { it.size >= sizeB.toInt() } ?: return null
        return a to b
    }

    private fun scanSymbols(
        symBytes: ByteArray,
        strBytes: ByteArray,
        entSize: Int,
        elf64: Boolean,
        names: List<String>,
        want: Set<String>,
        loadBias: Long,
        source: String,
    ): Symbol? {
        val found = HashMap<String, Symbol>()
        var off = 0
        while (off + entSize <= symBytes.size) {
            val stName = u32(symBytes, off).toInt()
            val stShndx = u16(symBytes, off + if (elf64) 6 else 14)
            val stValue = if (elf64) u64(symBytes, off + 8) else u32(symBytes, off + 4)
            val stSize = if (elf64) u64(symBytes, off + 16) else u32(symBytes, off + 8)
            if (stShndx in 1 until SHN_LORESERVE && stValue > 0L && stName in 1 until strBytes.size) {
                val name = cString(strBytes, stName)
                if (name in want) {
                    val va = loadBias + stValue
                    if (va > 0L) {
                        found[name] = Symbol(name, va, stSize, source)
                        if (name == names.first()) return found[name]
                    }
                }
            }
            off += entSize
        }
        return names.firstNotNullOfOrNull { found[it] }
    }

    private fun vaToFileOffset(va: Long, loads: List<LoadSeg>): Long? {
        for (seg in loads) {
            if (va >= seg.vaddr && (va - seg.vaddr) < seg.filesz) return seg.offset + (va - seg.vaddr)
        }
        return null
    }

    /** Compute runtime load bias for a PIE (`ET_DYN`) executable from `/proc/<pid>/maps`. */
    private fun computePieBias(maps: String?, exeName: String, loads: List<LoadSeg>): Long? {
        if (maps.isNullOrBlank()) return null
        val lineRe = Regex("^([0-9a-f]+)-([0-9a-f]+)\\s+\\S+\\s+([0-9a-f]+)\\s+\\S+\\s+\\S+\\s*(.*)$")
        for (raw in maps.lines()) {
            val m = lineRe.find(raw.trim()) ?: continue
            val path = m.groupValues[4].trim().removeSuffix(" (deleted)")
            if (path.substringAfterLast('/') != exeName) continue
            val mapStart = m.groupValues[1].toLongOrNull(16) ?: continue
            val mapOff = m.groupValues[3].toLongOrNull(16) ?: continue
            val seg = loads.firstOrNull { seg ->
                val segStart = seg.offset and -4096L
                seg.filesz > 0 && mapOff >= segStart && (mapOff - segStart) < (seg.offset - segStart) + seg.filesz
            }
            return if (seg != null) mapStart - ((seg.vaddr - seg.offset) + mapOff) else mapStart - mapOff
        }
        return null
    }

    private fun cString(b: ByteArray, start: Int): String {
        var end = start
        while (end < b.size && b[end] != 0.toByte()) end++
        return String(b, start, end - start, Charsets.ISO_8859_1)
    }

    private fun u16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24)

    private fun u64(b: ByteArray, o: Int): Long =
        u32(b, o) or (u32(b, o + 4) shl 32)
}
