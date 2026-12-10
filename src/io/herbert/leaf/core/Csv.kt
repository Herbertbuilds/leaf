package io.herbert.leaf.core

/**
 * CSV as a grid, not as a wall of text. Handles quoted fields (including delimiters and
 * newlines inside quotes), escaped quotes, and comma, semicolon or tab files. Rendering
 * is capped exactly like the XLSX reader so a huge export cannot build an enormous page.
 */
object Csv {

    private const val MAX_ROWS = 3000
    private const val MAX_COLS = 100
    private const val MAX_CELLS = 40000
    private const val MAX_CELL_CHARS = 2000

    fun toHtml(src: String): String {
        val text = src.removePrefix("\uFEFF")
        if (text.isBlank()) return "<p><i>Empty sheet</i></p>"
        val delimiter = delimiterOf(text)
        val rows = ArrayList<ArrayList<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        var cells = 0

        fun endField() {
            if (row.size < MAX_COLS && cells < MAX_CELLS) {
                row.add(field.toString().take(MAX_CELL_CHARS))
                cells++
            }
            field.setLength(0)
        }

        fun endRow() {
            endField()
            if (rows.size < MAX_ROWS && row.isNotEmpty()) rows.add(row)
            row = ArrayList()
        }

        while (i < text.length && rows.size < MAX_ROWS && cells < MAX_CELLS) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        quoted = false
                    }
                } else {
                    field.append(c)
                }
            } else when (c) {
                '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                delimiter -> endField()
                '\n' -> endRow()
                '\r' -> if (i + 1 < text.length && text[i + 1] == '\n') Unit else endRow()
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()

        if (rows.isEmpty()) return "<p><i>Empty sheet</i></p>"
        val columns = rows.maxOfOrNull { it.size } ?: 0
        if (columns <= 0) return "<p><i>Empty sheet</i></p>"

        // Width follows the longest cell, the way the spreadsheet grid does.
        val widths = IntArray(columns)
        for (line in rows) {
            for (c in line.indices) if (line[c].length > widths[c]) widths[c] = line[c].length
        }
        val rowDigits = rows.size.toString().length

        return buildString(256 + cells * 24) {
            append("<table class=\"grid\"><colgroup><col style=\"width:")
                .append(rowDigits + 3).append("ch\">")
            for (c in 0 until columns) {
                append("<col style=\"width:").append((widths[c] + 2).coerceIn(7, 46)).append("ch\">")
            }
            append("</colgroup><thead><tr><th class=\"corner\"></th>")
            for (c in 0 until columns) append("<th>").append(colName(c)).append("</th>")
            append("</tr></thead><tbody>")
            for (r in rows.indices) {
                append("<tr><th>").append(r + 1).append("</th>")
                val line = rows[r]
                for (c in 0 until columns) {
                    val cell = line.getOrNull(c).orEmpty()
                    append("<td")
                    if (isNumber(cell)) append(" class=\"n\"")
                    append('>').append(Html.esc(cell)).append("</td>")
                }
                append("</tr>")
            }
            append("</tbody></table>")
            if (rows.size >= MAX_ROWS || cells >= MAX_CELLS) {
                append("<p class=\"note\">This file is very large; Leaf shows the first ")
                    .append(rows.size).append(" rows.</p>")
            }
        }
    }

    /**
     * Picks the separator from the first lines, ignoring quotes. Semicolon exports are
     * common in Europe and TSV is common everywhere; a one-column comma file still falls
     * back to comma harmlessly.
     */
    private fun delimiterOf(src: String): Char {
        val counts = intArrayOf(0, 0, 0)
        val chars = charArrayOf(',', ';', '\t')
        var quoted = false
        var lines = 0
        for (c in src) {
            if (c == '"') quoted = !quoted
            if (quoted) continue
            if (c == '\n') {
                if (++lines >= 20) break
                continue
            }
            val at = chars.indexOf(c)
            if (at >= 0) counts[at]++
        }
        var best = 0
        for (i in counts.indices) if (counts[i] > counts[best]) best = i
        return chars[best]
    }

    private fun isNumber(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        return t.replace(",", "").toDoubleOrNull() != null
    }

    private fun colName(index: Int): String {
        var n = index + 1
        val sb = StringBuilder(3)
        while (n > 0) {
            val r = (n - 1) % 26
            sb.append('A' + r)
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }
}
