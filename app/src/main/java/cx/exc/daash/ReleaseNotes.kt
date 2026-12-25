// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package cx.exc.daash

import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.widget.Toast
import android.widget.TextView
import android.text.method.LinkMovementMethod
import android.net.Uri
import android.content.Intent
import android.app.Activity
import android.text.Spanned
import androidx.core.text.HtmlCompat

/**
 * Formats GitHub release-note Markdown for in-app dialogs. Covers the subset we actually ship
 * (headings, bold, bullets, links) so riders see readable text instead of raw `#` / `**` markers.
 */
object ReleaseNotes {
    /** Offer [release]: download it, skip it, or decide later. */
    fun show(activity: Activity, release: UpdateChecker.Release) {
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(str(R.string.update_available, release.version))
            .setMessage(toSpanned(release.notes))
            .setPositiveButton(str(R.string.download)) { _, _ ->
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
                } catch (_: Exception) {
                    Toast.makeText(activity, R.string.main_download_failed, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(str(R.string.update_skip)) { _, _ -> UpdateChecker.skip(activity, release.version) }
            .setNeutralButton(str(R.string.later), null)
            .show()
        // Make the links in the notes tappable.
        dialog.findViewById<TextView>(android.R.id.message)?.movementMethod = LinkMovementMethod.getInstance()
    }


    fun toSpanned(markdown: String, maxChars: Int = 4000): Spanned {
        val src = markdown.trim().take(maxChars)
        if (src.isEmpty()) {
            return HtmlCompat.fromHtml(
                "A newer version of DAASH is available.",
                HtmlCompat.FROM_HTML_MODE_LEGACY,
            )
        }
        return HtmlCompat.fromHtml(markdownToHtml(src), HtmlCompat.FROM_HTML_MODE_LEGACY)
    }

    internal fun markdownToHtml(md: String): String {
        val out = StringBuilder()
        for (rawLine in md.replace("\r\n", "\n").replace('\r', '\n').lines()) {
            val trimmed = rawLine.trim()
            when {
                trimmed.isEmpty() || trimmed == "---" || trimmed == "***" || trimmed == "___" -> {
                    out.append("<br>")
                }
                trimmed.startsWith("#") -> {
                    val title = trimmed.trimStart('#').trim()
                    if (title.isNotEmpty()) {
                        out.append("<b>").append(formatInline(title)).append("</b><br>")
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    out.append("• ").append(formatInline(trimmed.substring(2).trim())).append("<br>")
                }
                else -> {
                    out.append(formatInline(trimmed)).append("<br>")
                }
            }
        }
        return out.toString().removeSuffix("<br>")
    }

    /** Escape HTML, then restore bold/link markup pulled out beforehand. */
    private fun formatInline(text: String): String {
        val holds = mutableListOf<String>()
        fun hold(html: String): String {
            holds += html
            return "\uE000${holds.lastIndex}\uE001"
        }
        var s = text
        s = LINK_RE.replace(s) { m ->
            hold("<a href=\"${escapeAttr(m.groupValues[2])}\">${escape(m.groupValues[1])}</a>")
        }
        s = BOLD_RE.replace(s) { m ->
            hold("<b>${escape(m.groupValues[1])}</b>")
        }
        s = escape(s)
        holds.forEachIndexed { i, html ->
            s = s.replace("\uE000$i\uE001", html)
        }
        return s
    }

    private fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    private fun escapeAttr(s: String): String = escape(s).replace("\"", "&quot;")

    private val BOLD_RE = Regex("""\*\*(.+?)\*\*""")
    private val LINK_RE = Regex("""\[([^\]]+)\]\(([^)]+)\)""")
}