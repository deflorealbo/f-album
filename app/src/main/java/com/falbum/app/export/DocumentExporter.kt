package com.falbum.app.export

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.style.AlignmentSpan
import android.text.Layout
import android.text.Spanned
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.text.Html
import com.falbum.app.data.Note
import com.falbum.app.editor.RichText
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

 data class ExportChapter(val title: String, val html: String, val justified: Boolean = false)

object DocumentExporter {
    fun noteChapter(note: Note) = ExportChapter(note.title, note.html, note.justified)

    fun writeTxt(chapters: List<ExportChapter>, output: OutputStream) {
        val text = buildString {
            chapters.forEachIndexed { index, chapter ->
                if (index > 0) append("\n\n")
                append(chapter.title)
                append("\n\n")
                append(RichText.plainText(chapter.html))
            }
        }
        output.write(text.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    fun writeDocx(chapters: List<ExportChapter>, output: OutputStream) {
        val documentXml = buildDocumentXml(chapters)
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            putTextEntry(zip, "[Content_Types].xml", CONTENT_TYPES)
            putTextEntry(zip, "_rels/.rels", ROOT_RELS)
            putTextEntry(zip, "word/document.xml", documentXml)
        }
    }

    fun writePdf(chapters: List<ExportChapter>, output: OutputStream) {
        val document = PdfDocument()
        try {
            val content = buildPdfText(chapters)
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 12f
                typeface = Typeface.create("serif", Typeface.NORMAL)
            }
            val pageWidth = 595
            val pageHeight = 842
            val marginLeft = 50
            val marginRight = 50
            val marginTop = 48
            val marginBottom = 48
            val contentWidth = pageWidth - marginLeft - marginRight
            val contentHeight = pageHeight - marginTop - marginBottom

            val layout = StaticLayout.Builder.obtain(content, 0, content.length, paint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(true)
                .setLineSpacing(1.5f, 1f)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .setJustificationMode(if (chapters.any { it.justified }) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE)
                .build()

            var firstLine = 0
            var pageNumber = 1
            while (firstLine < layout.lineCount) {
                val firstTop = layout.getLineTop(firstLine)
                var lastLine = firstLine
                while (lastLine + 1 < layout.lineCount &&
                    layout.getLineBottom(lastLine + 1) - firstTop <= contentHeight) {
                    lastLine++
                }

                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                val page = document.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(android.graphics.Color.WHITE)
                canvas.save()
                canvas.clipRect(
                    marginLeft.toFloat(),
                    marginTop.toFloat(),
                    (pageWidth - marginRight).toFloat(),
                    (pageHeight - marginBottom).toFloat()
                )
                canvas.translate(marginLeft.toFloat(), marginTop.toFloat() - firstTop)
                layout.draw(canvas)
                canvas.restore()
                document.finishPage(page)

                firstLine = lastLine + 1
                pageNumber++
            }
            if (layout.lineCount == 0) {
                val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
                document.startPage(pageInfo).also { document.finishPage(it) }
            }
            document.writeTo(output)
            output.flush()
        } finally {
            document.close()
        }
    }

    private fun buildPdfText(chapters: List<ExportChapter>): SpannableStringBuilder {
        val result = SpannableStringBuilder()
        chapters.forEachIndexed { index, chapter ->
            if (index > 0) result.append("\n\n")
            val titleStart = result.length
            result.append(chapter.title.ifBlank { "Без названия" })
            result.setSpan(
                StyleSpan(Typeface.BOLD),
                titleStart,
                result.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            result.setSpan(
                android.text.style.AbsoluteSizeSpan(18, true),
                titleStart,
                result.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            result.append("\n")
            val body = RichText.fromHtml(chapter.html)
            result.append(body)
            if (result.isNotEmpty() && result.last() != '\n') result.append("\n")
        }
        if (result.isEmpty()) result.append("\n")
        return result
    }

    private data class RunStyle(
        val bold: Boolean,
        val italic: Boolean,
        val underline: Boolean,
        val strike: Boolean,
        val foreground: Int?,
        val background: Int?
    )

    private fun buildDocumentXml(chapters: List<ExportChapter>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
        append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
        append("<w:body>")
        chapters.forEachIndexed { index, chapter ->
            appendHeadingParagraph(chapter.title, index > 0)
            appendBodyParagraphs(RichText.fromHtml(chapter.html), chapter.justified)
        }
        append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
        append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>")
        append("</w:body></w:document>")
    }

    private fun StringBuilder.appendHeadingParagraph(title: String, newPage: Boolean) {
        append("<w:p><w:pPr>")
        if (newPage) append("<w:pageBreakBefore/>")
        append("<w:spacing w:after=\"160\"/>")
        append("</w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"32\"/><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/></w:rPr>")
        appendTextRun(title.ifBlank { "Без названия" })
        append("</w:r></w:p>")
    }

    private fun StringBuilder.appendBodyParagraphs(text: Spanned, justified: Boolean) {
        val raw = text.toString()
        if (raw.isEmpty()) {
            append("<w:p><w:pPr><w:ind w:firstLine=\"720\"/></w:pPr></w:p>")
            return
        }
        var paragraphStart = 0
        while (paragraphStart <= raw.length) {
            val newline = raw.indexOf('\n', paragraphStart)
            val paragraphEnd = if (newline < 0) raw.length else newline
            appendOneParagraph(text, paragraphStart, paragraphEnd, justified)
            if (newline < 0) break
            paragraphStart = newline + 1
            if (paragraphStart == raw.length) break
        }
    }

    private fun StringBuilder.appendOneParagraph(text: Spanned, rawStart: Int, rawEnd: Int, justified: Boolean) {
        var contentStart = rawStart
        val hasFirstLineTab = rawStart < rawEnd && text[rawStart] == '\t'
        if (hasFirstLineTab) contentStart++

        val alignSpan = if (rawEnd > rawStart) {
            text.getSpans(rawStart, minOf(rawEnd + 1, text.length), AlignmentSpan.Standard::class.java).firstOrNull {
                text.getSpanStart(it) == rawStart && text.getSpanEnd(it) > rawStart
            }
        } else null
        val alignmentValue = when (alignSpan?.alignment) {
            Layout.Alignment.ALIGN_CENTER -> "center"
            Layout.Alignment.ALIGN_OPPOSITE -> "right"
            else -> if (justified) "both" else "left"
        }

        append("<w:p><w:pPr>")
        append("<w:jc w:val=\"").append(alignmentValue).append("\"/>")
        if (hasFirstLineTab) append("<w:ind w:firstLine=\"720\"/>")
        append("</w:pPr>")
        appendRuns(text, contentStart, rawEnd)
        append("</w:p>")
    }

    private fun StringBuilder.appendRuns(text: Spanned, start: Int, end: Int) {
        if (start >= end) return
        val styles = Array(end - start) { index -> styleAt(text, start + index) }
        var runStart = 0
        while (runStart < styles.size) {
            val style = styles[runStart]
            var runEnd = runStart + 1
            while (runEnd < styles.size && styles[runEnd] == style) runEnd++
            append("<w:r>")
            appendRunProperties(style)
            append("<w:t xml:space=\"preserve\">")
            var i = runStart
            while (i < runEnd) {
                val character = text[start + i]
                if (character == '\t') {
                    append("</w:t></w:r><w:r>")
                    appendRunProperties(style)
                    append("<w:tab/></w:r><w:r>")
                    appendRunProperties(style)
                    append("<w:t xml:space=\"preserve\">")
                } else if (character != '\r') {
                    append(xmlEscape(character.toString()))
                }
                i++
            }
            append("</w:t></w:r>")
            runStart = runEnd
        }
    }

    private fun styleAt(text: Spanned, position: Int): RunStyle {
        var fontStyle = 0
        text.getSpans(position, position + 1, StyleSpan::class.java).forEach { span ->
            if (text.getSpanStart(span) <= position && text.getSpanEnd(span) > position) {
                fontStyle = fontStyle or span.style
            }
        }
        val underline = text.getSpans(position, position + 1, UnderlineSpan::class.java).any {
            text.getSpanStart(it) <= position && text.getSpanEnd(it) > position
        }
        val strike = text.getSpans(position, position + 1, StrikethroughSpan::class.java).any {
            text.getSpanStart(it) <= position && text.getSpanEnd(it) > position
        }
        val foreground = text.getSpans(position, position + 1, ForegroundColorSpan::class.java).firstOrNull {
            text.getSpanStart(it) <= position && text.getSpanEnd(it) > position
        }?.foregroundColor
        val background = text.getSpans(position, position + 1, BackgroundColorSpan::class.java).firstOrNull {
            text.getSpanStart(it) <= position && text.getSpanEnd(it) > position
        }?.backgroundColor
        return RunStyle(
            bold = fontStyle and Typeface.BOLD != 0,
            italic = fontStyle and Typeface.ITALIC != 0,
            underline = underline,
            strike = strike,
            foreground = foreground,
            background = background
        )
    }

    private fun StringBuilder.appendRunProperties(style: RunStyle) {
        if (!style.bold && !style.italic && !style.underline && !style.strike &&
            style.foreground == null && style.background == null) return
        append("<w:rPr>")
        append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>")
        if (style.bold) append("<w:b/>")
        if (style.italic) append("<w:i/>")
        if (style.underline) append("<w:u w:val=\"single\"/>")
        if (style.strike) append("<w:strike/>")
        style.foreground?.let { append("<w:color w:val=\"").append(RichText.colorToHex(it)).append("\"/>") }
        style.background?.let { append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"").append(RichText.colorToHex(it)).append("\"/>") }
        append("</w:rPr>")
    }

    private fun StringBuilder.appendTextRun(value: String) {
        value.forEach { ch ->
            if (ch == '\t') append("<w:tab/>") else append(xmlEscape(ch.toString()))
        }
    }

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun putTextEntry(zip: ZipOutputStream, name: String, content: String) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private const val CONTENT_TYPES = """
        <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
          <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
          <Default Extension="xml" ContentType="application/xml"/>
          <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
        </Types>
    """

    private const val ROOT_RELS = """
        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
          <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
        </Relationships>
    """
}
