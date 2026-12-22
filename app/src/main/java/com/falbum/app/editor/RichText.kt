package com.falbum.app.editor

import android.graphics.Color
import android.text.style.AlignmentSpan
import android.text.Editable
import android.text.Html
import android.text.Layout
import android.text.Spanned
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan

object RichText {
    const val BOLD = 1
    const val ITALIC = 2

    /** Immutable alignment captured before Android mutates paragraph spans during an edit. */
    data class ParagraphAlignmentRecord(
        val start: Int,
        val end: Int,
        val alignment: Layout.Alignment,
        val content: String
    )

    data class CharacterFormat(
        var fontStyle: Int = 0,
        var underline: Boolean = false,
        var strike: Boolean = false,
        var foreground: Int? = null,
        var background: Int? = null
    )

    // Private-use markers are serialized into the HTML so Android's HTML parser
    // cannot silently collapse empty paragraphs or discard paragraph alignment.
    // They are removed before the text is displayed or copied/exported.
    private const val MARK_CENTER = '\uE000'
    private const val MARK_RIGHT = '\uE001'
    private const val MARK_EMPTY = '\uE002'
    private const val MARK_EMPTY_CENTER = '\uE003'
    private const val MARK_EMPTY_RIGHT = '\uE004'

    private class ChecklistStrikeSpan : StrikethroughSpan()
    private class ChecklistDimSpan(color: Int) : ForegroundColorSpan(color)

    fun fromHtml(html: String): SpannableStringBuilder {
        if (html.isBlank()) return SpannableStringBuilder("")
        val parsed = SpannableStringBuilder(Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT))
        restoreParagraphMetadata(parsed)
        applyChecklistVisuals(parsed, Color.rgb(135, 135, 135))
        return parsed
    }

    /** Checked checklist rows are styled from their checkbox character, not baked
     * into user formatting. This keeps the visual state reversible and persistent. */
    fun applyChecklistVisuals(editable: Spannable, dimColor: Int) {
        editable.getSpans(0, editable.length, ChecklistStrikeSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, ChecklistDimSpan::class.java).forEach { editable.removeSpan(it) }
        val value = editable.toString()
        var lineStart = 0
        while (lineStart <= value.length) {
            val newline = value.indexOf('\n', lineStart)
            val lineEnd = if (newline < 0) value.length else newline
            if (value.startsWith("☑ ", lineStart) && lineEnd > lineStart + 2) {
                editable.setSpan(ChecklistStrikeSpan(), lineStart + 2, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                editable.setSpan(ChecklistDimSpan(dimColor), lineStart + 2, lineEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (newline < 0) break
            lineStart = newline + 1
        }
    }

    fun toHtml(text: Spanned): String {
        // IMEs may temporarily underline the word currently being composed.
        // Do not serialize that visual composition underline as document formatting.
        val stableCopy = SpannableStringBuilder(text)
        if (stableCopy.isEmpty()) {
            return Html.toHtml(stableCopy, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
        }
        stableCopy.getSpans(0, stableCopy.length, UnderlineSpan::class.java)
            .filter { isComposingUnderline(stableCopy, it) }
            .forEach { stableCopy.removeSpan(it) }
        stableCopy.getSpans(0, stableCopy.length, ChecklistStrikeSpan::class.java).forEach { stableCopy.removeSpan(it) }
        stableCopy.getSpans(0, stableCopy.length, ChecklistDimSpan::class.java).forEach { stableCopy.removeSpan(it) }

        val insertions = mutableListOf<Pair<Int, Char>>()
        val raw = stableCopy.toString()
        var paragraphStart = 0
        while (paragraphStart <= raw.length) {
            val newline = raw.indexOf('\n', paragraphStart)
            val paragraphEnd = if (newline < 0) raw.length else newline
            val paragraphIsEmpty = raw.substring(paragraphStart, paragraphEnd).all { it.isWhitespace() }
            val preserveEmptyParagraph = paragraphIsEmpty &&
                raw.substring(0, paragraphStart).any { !it.isWhitespace() } &&
                raw.substring(paragraphEnd).any { !it.isWhitespace() }
            val alignment = stableCopy.getSpans(
                paragraphStart,
                (paragraphEnd.coerceAtLeast(paragraphStart + 1)).coerceAtMost(stableCopy.length),
                AlignmentSpan.Standard::class.java
            ).firstOrNull { span ->
                stableCopy.getSpanStart(span) == paragraphStart &&
                    stableCopy.getSpanEnd(span) > paragraphStart
            }?.alignment

            val marker = when {
                preserveEmptyParagraph && alignment == Layout.Alignment.ALIGN_CENTER -> MARK_EMPTY_CENTER
                preserveEmptyParagraph && alignment == Layout.Alignment.ALIGN_OPPOSITE -> MARK_EMPTY_RIGHT
                preserveEmptyParagraph -> MARK_EMPTY
                alignment == Layout.Alignment.ALIGN_CENTER -> MARK_CENTER
                alignment == Layout.Alignment.ALIGN_OPPOSITE -> MARK_RIGHT
                else -> null
            }
            if (marker != null) insertions.add(paragraphStart to marker)
            if (newline < 0) break
            paragraphStart = newline + 1
        }

        // The metadata markers replace native alignment markup. This makes the
        // round-trip independent of differences between Android HTML parser modes.
        stableCopy.getSpans(0, stableCopy.length, AlignmentSpan.Standard::class.java)
            .forEach { stableCopy.removeSpan(it) }
        insertions.asReversed().forEach { (position, marker) ->
            stableCopy.insert(position, marker.toString())
        }
        return Html.toHtml(stableCopy, Html.TO_HTML_PARAGRAPH_LINES_CONSECUTIVE)
    }

    private fun restoreParagraphMetadata(text: SpannableStringBuilder) {
        val markerPositions = mutableListOf<Pair<Int, Char>>()
        for (index in 0 until text.length) {
            val char = text[index]
            if (char in MARK_CENTER..MARK_EMPTY_RIGHT) markerPositions.add(index to char)
        }
        var removedBefore = 0
        markerPositions.forEach { (originalPosition, marker) ->
            val position = (originalPosition - removedBefore).coerceIn(0, text.length - 1)
            text.delete(position, position + 1)
            removedBefore++

            val alignment = when (marker) {
                MARK_CENTER, MARK_EMPTY_CENTER -> Layout.Alignment.ALIGN_CENTER
                MARK_RIGHT, MARK_EMPTY_RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
                else -> null
            }
            if (alignment != null) {
                val paragraphStart = text.toString().lastIndexOf('\n', position - 1) + 1
                val nextNewline = text.toString().indexOf('\n', position)
                val paragraphEnd = if (nextNewline < 0) text.length else nextNewline + 1
                if (paragraphEnd > paragraphStart) {
                    text.getSpans(paragraphStart, paragraphEnd, AlignmentSpan.Standard::class.java)
                        .filter { text.getSpanStart(it) < paragraphEnd && text.getSpanEnd(it) > paragraphStart }
                        .forEach { text.removeSpan(it) }
                    text.setSpan(
                        AlignmentSpan.Standard(alignment),
                        paragraphStart,
                        paragraphEnd,
                        Spannable.SPAN_PARAGRAPH
                    )
                }
            }
        }
    }

    fun plainText(html: String): String = fromHtml(html).toString()

    fun toggleFontStyle(editable: Editable, start: Int, end: Int, bit: Int): Boolean {
        if (start >= end) return false
        val formats = readFormats(editable)
        val shouldEnable = (start until end).any { formats[it].fontStyle and bit == 0 }
        for (i in start until end) {
            formats[i].fontStyle = if (shouldEnable) {
                formats[i].fontStyle or bit
            } else {
                formats[i].fontStyle and bit.inv()
            }
        }
        writeFormats(editable, formats)
        return shouldEnable
    }

    fun toggleUnderline(editable: Editable, start: Int, end: Int): Boolean {
        if (start >= end) return false
        val formats = readFormats(editable)
        val shouldEnable = (start until end).any { !formats[it].underline }
        for (i in start until end) formats[i].underline = shouldEnable
        writeFormats(editable, formats)
        return shouldEnable
    }

    fun toggleStrike(editable: Editable, start: Int, end: Int): Boolean {
        if (start >= end) return false
        val formats = readFormats(editable)
        val shouldEnable = (start until end).any { !formats[it].strike }
        for (i in start until end) formats[i].strike = shouldEnable
        writeFormats(editable, formats)
        return shouldEnable
    }

    fun setHighlight(editable: Editable, start: Int, end: Int, color: Int) {
        if (start >= end) return
        val formats = readFormats(editable)
        for (i in start until end) formats[i].background = color
        writeFormats(editable, formats)
    }

    fun setForeground(editable: Editable, start: Int, end: Int, color: Int) {
        if (start >= end) return
        val formats = readFormats(editable)
        for (i in start until end) formats[i].foreground = color
        writeFormats(editable, formats)
    }

    fun clearHighlight(editable: Editable, start: Int, end: Int) {
        if (start >= end) return
        val formats = readFormats(editable)
        for (i in start until end) formats[i].background = null
        writeFormats(editable, formats)
    }

    fun clearForeground(editable: Editable, start: Int, end: Int) {
        if (start >= end) return
        val formats = readFormats(editable)
        for (i in start until end) formats[i].foreground = null
        writeFormats(editable, formats)
    }

    /** Capture one explicit alignment per paragraph before a text mutation. */
    fun captureParagraphAlignments(text: Spanned): List<ParagraphAlignmentRecord> {
        return paragraphRanges(text).map { (start, end) ->
            val queryEnd = minOf(text.length, maxOf(start + 1, end))
            val alignment = text.getSpans(start, queryEnd, AlignmentSpan.Standard::class.java)
                .firstOrNull { span ->
                    text.getSpanStart(span) == start && text.getSpanEnd(span) > start
                }?.alignment ?: Layout.Alignment.ALIGN_NORMAL
            val content = text.subSequence(start, end).toString().removeSuffix("\n")
            ParagraphAlignmentRecord(start, end, alignment, content)
        }
    }

    /**
     * Restore alignments after one TextWatcher edit using the pre-edit paragraph map.
     * AlignmentSpan is a ParagraphStyle: Android moves its boundary flags when a
     * newline is inserted/deleted. Reading those already-mutated spans can transfer
     * centre/right alignment to an adjacent paragraph. Instead map new paragraph
     * starts back to their pre-edit character positions and rebuild every span.
     */
    fun restoreParagraphAlignmentsAfterEdit(
        editable: Editable,
        previous: List<ParagraphAlignmentRecord>,
        editStart: Int,
        removedCount: Int,
        insertedText: String
    ) {
        if (editable.isEmpty()) return
        val insertionEnd = editStart + insertedText.length
        val insertedHasNewline = insertedText.contains('\n')
        val ranges = paragraphRanges(editable)

        val alignmentByParagraph = ranges.map { (newStart, newEnd) ->
            val oldPosition: Int? = when {
                newStart < editStart -> newStart
                newStart >= insertionEnd -> newStart - insertedText.length + removedCount
                !insertedHasNewline -> editStart
                newStart == editStart -> editStart
                else -> null // A newly pasted interior paragraph gets the normal alignment.
            }
            val oldAlignment = oldPosition?.let { position ->
                previous.firstOrNull { position >= it.start && position < it.end }?.alignment
                    ?: previous.lastOrNull()?.takeIf { position == it.end }?.alignment
            } ?: Layout.Alignment.ALIGN_NORMAL
            val paragraphText = editable.subSequence(newStart, newEnd).toString().removeSuffix("\n")
            if (paragraphText.isBlank()) Layout.Alignment.ALIGN_NORMAL else oldAlignment
        }

        editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java)
            .forEach(editable::removeSpan)
        ranges.forEachIndexed { index, (start, end) ->
            val paragraphText = editable.subSequence(start, end).toString().removeSuffix("\n")
            val alignment = alignmentByParagraph[index]
            if (paragraphText.isNotBlank() && alignment != Layout.Alignment.ALIGN_NORMAL && end > start) {
                editable.setSpan(
                    AlignmentSpan.Standard(alignment),
                    start,
                    end,
                    Spannable.SPAN_PARAGRAPH
                )
            }
        }
    }

    /**
     * Restore alignments after controlled multi-paragraph operations (adding/removing
     * blank lines, adding indentation, inserting a divider/list marker). Unchanged
     * paragraph text keeps its prior alignment; new or transformed lines default left.
     * Matching is order-preserving and ignores only leading indentation whitespace.
     */
    fun restoreParagraphAlignmentsByContent(
        editable: Editable,
        previous: List<ParagraphAlignmentRecord>
    ) {
        if (editable.isEmpty()) return
        fun normalized(value: String): String = value.trimStart(' ', '\t', '\u00A0', '\u2007', '\u202F', '\u205F', '\u3000')
        val used = BooleanArray(previous.size)
        var cursor = 0
        val ranges = paragraphRanges(editable)
        val alignments = ranges.map { (start, end) ->
            val content = editable.subSequence(start, end).toString().removeSuffix("\n")
            if (content.isBlank()) return@map Layout.Alignment.ALIGN_NORMAL
            val key = normalized(content)
            var match = (cursor until previous.size).firstOrNull { !used[it] && normalized(previous[it].content) == key }
            if (match == null) match = previous.indices.firstOrNull { !used[it] && normalized(previous[it].content) == key }
            if (match == null) {
                Layout.Alignment.ALIGN_NORMAL
            } else {
                used[match] = true
                cursor = match + 1
                previous[match].alignment
            }
        }
        editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java)
            .forEach(editable::removeSpan)
        ranges.forEachIndexed { index, (start, end) ->
            if (alignments[index] != Layout.Alignment.ALIGN_NORMAL && end > start) {
                editable.setSpan(
                    AlignmentSpan.Standard(alignments[index]),
                    start,
                    end,
                    Spannable.SPAN_PARAGRAPH
                )
            }
        }
    }

    /**
     * Rebuild paragraph spans from one alignment value per paragraph. This is a
     * normalization fallback for controlled programmatic edits. User edits should
     * prefer restoreParagraphAlignmentsAfterEdit() with a pre-edit snapshot.
     */
    fun normalizeParagraphAlignments(editable: Editable) {
        if (editable.isEmpty()) return
        val ranges = paragraphRanges(editable)
        val existing = editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java).map { span ->
            Triple(editable.getSpanStart(span), editable.getSpanEnd(span), span.alignment)
        }
        // A span belongs only to the paragraph whose first character is its exact
        // start. Never infer alignment from a span that merely overlaps this row:
        // that is what made centred dividers infect neighbouring paragraphs.
        val alignments = ranges.map { (start, end) ->
            val paragraphText = editable.subSequence(start, end).toString().removeSuffix("\n")
            if (paragraphText.isBlank()) Layout.Alignment.ALIGN_NORMAL
            else existing.firstOrNull { (spanStart, spanEnd, _) -> spanStart == start && spanEnd > start }?.third
                ?: Layout.Alignment.ALIGN_NORMAL
        }
        editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java).forEach(editable::removeSpan)
        ranges.forEachIndexed { index, (start, end) ->
            val paragraphText = editable.subSequence(start, end).toString().removeSuffix("\n")
            val value = alignments[index]
            if (paragraphText.isNotBlank() && value != Layout.Alignment.ALIGN_NORMAL && end > start) {
                editable.setSpan(
                    AlignmentSpan.Standard(value),
                    start,
                    end,
                    Spannable.SPAN_PARAGRAPH
                )
            }
        }
    }

    /** Applies alignment only to the paragraphs actually touched by the selection. */
    fun applyAlignment(editable: Editable, selectionStart: Int, selectionEnd: Int, alignment: Layout.Alignment) {
        if (editable.isEmpty()) return
        val ranges = paragraphRanges(editable)
        if (ranges.isEmpty()) return
        val existing = editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java).map { span ->
            Triple(editable.getSpanStart(span), editable.getSpanEnd(span), span.alignment)
        }
        val alignments = ranges.map { (start, end) ->
            val paragraphText = editable.subSequence(start, end).toString().removeSuffix("\n")
            if (paragraphText.isBlank()) Layout.Alignment.ALIGN_NORMAL
            else existing.firstOrNull { (spanStart, spanEnd, _) -> spanStart == start && spanEnd > start }?.third
                ?: Layout.Alignment.ALIGN_NORMAL
        }.toMutableList()

        val low = minOf(selectionStart, selectionEnd).coerceIn(0, editable.length)
        val high = maxOf(selectionStart, selectionEnd).coerceIn(0, editable.length)
        val selectedParagraphs = if (low == high) {
            val position = if (low >= editable.length) editable.length - 1 else low
            ranges.indices.filter { index ->
                val (start, end) = ranges[index]
                position >= start && position < end
            }
        } else {
            ranges.indices.filter { index ->
                val (start, end) = ranges[index]
                // A selection ending exactly at the next paragraph start does not
                // include that next paragraph.
                end > low && start < high
            }
        }
        selectedParagraphs.forEach { index -> alignments[index] = alignment }

        editable.getSpans(0, editable.length, AlignmentSpan.Standard::class.java).forEach(editable::removeSpan)
        ranges.forEachIndexed { index, (start, end) ->
            val paragraphText = editable.subSequence(start, end).toString().removeSuffix("\n")
            val value = alignments[index]
            if (paragraphText.isNotBlank() && value != Layout.Alignment.ALIGN_NORMAL && end > start) {
                editable.setSpan(
                    AlignmentSpan.Standard(value),
                    start,
                    end,
                    Spannable.SPAN_PARAGRAPH
                )
            }
        }
    }

    private fun paragraphRanges(text: CharSequence): List<Pair<Int, Int>> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<Pair<Int, Int>>()
        var start = 0
        val raw = text.toString()
        while (start < raw.length) {
            val newline = raw.indexOf('\n', start)
            val end = if (newline < 0) raw.length else newline + 1
            result.add(start to end)
            start = end
        }
        return result
    }

    private fun readFormats(text: Spanned): Array<CharacterFormat> {
        val result = Array(text.length) { CharacterFormat() }
        if (text.isEmpty()) return result
        val styleSpans = text.getSpans(0, text.length, StyleSpan::class.java)
        // Ignore the transient underline Android's keyboard uses for an active
        // composing word. Only explicit document UnderlineSpan instances count.
        val underlineSpans = text.getSpans(0, text.length, UnderlineSpan::class.java)
            .filterNot { isComposingUnderline(text, it) }
        val strikeSpans = text.getSpans(0, text.length, StrikethroughSpan::class.java)
            .filterNot { it is ChecklistStrikeSpan }
        val foregroundSpans = text.getSpans(0, text.length, ForegroundColorSpan::class.java)
            .filterNot { it is ChecklistDimSpan }
        val backgroundSpans = text.getSpans(0, text.length, BackgroundColorSpan::class.java)

        for (i in 0 until text.length) {
            val item = result[i]
            styleSpans.forEach { span ->
                if (covers(text, span, i)) item.fontStyle = item.fontStyle or span.style
            }
            item.underline = underlineSpans.any { covers(text, it, i) }
            item.strike = strikeSpans.any { covers(text, it, i) }
            foregroundSpans.firstOrNull { covers(text, it, i) }?.let {
                item.foreground = it.foregroundColor
            }
            backgroundSpans.firstOrNull { covers(text, it, i) }?.let {
                item.background = it.backgroundColor
            }
        }
        return result
    }

    private fun isComposingUnderline(text: Spanned, span: Any): Boolean =
        (text.getSpanFlags(span) and Spanned.SPAN_COMPOSING) != 0

    private fun covers(text: Spanned, span: Any, position: Int): Boolean =
        text.getSpanStart(span) <= position && text.getSpanEnd(span) > position

    private fun writeFormats(editable: Editable, formats: Array<CharacterFormat>) {
        if (formats.isEmpty()) return
        editable.getSpans(0, editable.length, StyleSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, UnderlineSpan::class.java)
            .filterNot { isComposingUnderline(editable, it) }
            .forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, StrikethroughSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, ForegroundColorSpan::class.java).forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, BackgroundColorSpan::class.java).forEach { editable.removeSpan(it) }

        var start = 0
        while (start < formats.size) {
            val current = formats[start]
            var end = start + 1
            while (end < formats.size && formats[end].fontStyle == current.fontStyle) end++
            if (current.fontStyle != 0) {
                editable.setSpan(StyleSpan(current.fontStyle), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            start = end
        }

        addBooleanSpans(editable, formats) { it.underline }
        addStrikeSpans(editable, formats)
        addColorSpans(editable, formats, true)
        addColorSpans(editable, formats, false)
        // Recreate derived checklist styling after rebuilding user formatting.
        applyChecklistVisuals(editable, Color.rgb(135, 135, 135))
    }

    private fun addBooleanSpans(editable: Editable, formats: Array<CharacterFormat>, getter: (CharacterFormat) -> Boolean) {
        var i = 0
        while (i < formats.size) {
            if (!getter(formats[i])) { i++; continue }
            val start = i
            while (i < formats.size && getter(formats[i])) i++
            editable.setSpan(UnderlineSpan(), start, i, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun addStrikeSpans(editable: Editable, formats: Array<CharacterFormat>) {
        var i = 0
        while (i < formats.size) {
            if (!formats[i].strike) { i++; continue }
            val start = i
            while (i < formats.size && formats[i].strike) i++
            editable.setSpan(StrikethroughSpan(), start, i, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun addColorSpans(editable: Editable, formats: Array<CharacterFormat>, isBackground: Boolean) {
        var i = 0
        while (i < formats.size) {
            val color = if (isBackground) formats[i].background else formats[i].foreground
            if (color == null) { i++; continue }
            val start = i
            while (i < formats.size) {
                val next = if (isBackground) formats[i].background else formats[i].foreground
                if (next != color) break
                i++
            }
            if (isBackground) {
                editable.setSpan(BackgroundColorSpan(color), start, i, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                editable.setSpan(ForegroundColorSpan(color), start, i, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    fun colorToHex(color: Int): String = String.format("%06X", 0xFFFFFF and color)

    fun parseHexColor(value: String): Int? {
        val cleaned = value.trim().removePrefix("#")
        if (!cleaned.matches(Regex("[0-9a-fA-F]{6}"))) return null
        return try { Color.parseColor("#$cleaned") } catch (_: Exception) { null }
    }
}
