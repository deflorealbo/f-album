package com.falbum.app.data

import android.graphics.Color
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.AlignmentSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.graphics.Typeface
import com.falbum.app.editor.RichText
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Portable, self-contained f-album format. Rich HTML and manual history are preserved. */
object PortableLibraryCodec {
    private const val FORMAT_NAME = "f-album"
    private const val FORMAT_VERSION = 1
    private const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

    sealed class ImportedContent {
        data class FolderContent(val folder: Folder) : ImportedContent()
        data class NoteContent(val note: Note) : ImportedContent()
        data class LibraryContent(val folders: List<Folder>) : ImportedContent()
    }

    fun encodeFolder(folder: Folder): String = JSONObject()
        .put("format", FORMAT_NAME)
        .put("formatVersion", FORMAT_VERSION)
        .put("type", "folder")
        .put("folder", folderToJson(folder))
        .toString(2)

    fun encodeNote(note: Note): String = JSONObject()
        .put("format", FORMAT_NAME)
        .put("formatVersion", FORMAT_VERSION)
        .put("type", "note")
        .put("note", noteToJson(note))
        .toString(2)

    fun decodePortable(source: String): ImportedContent? {
        val root = JSONObject(source)
        // Accept both the dedicated portable envelope and the app's internal
        // f-album-library.json structure for compatibility with manual backups.
        if (root.optString("format") != FORMAT_NAME) {
            val rawFolders = root.optJSONArray("folders") ?: return null
            return ImportedContent.LibraryContent(parseFolders(rawFolders))
        }
        if (root.optInt("formatVersion", 1) > FORMAT_VERSION) {
            throw IllegalArgumentException("Файл создан более новой версией f-album")
        }
        return when (root.optString("type")) {
            "folder" -> root.optJSONObject("folder")?.let { ImportedContent.FolderContent(parseFolder(it)) }
            "note" -> root.optJSONObject("note")?.let { ImportedContent.NoteContent(parseNote(it)) }
            "library" -> root.optJSONArray("folders")?.let { ImportedContent.LibraryContent(parseFolders(it)) }
            else -> null
        }
    }

    private fun parseFolders(foldersJson: JSONArray): List<Folder> {
        val folders = mutableListOf<Folder>()
        for (index in 0 until foldersJson.length()) {
            val folderJson = foldersJson.optJSONObject(index) ?: continue
            folders.add(parseFolder(folderJson))
        }
        return folders
    }

    fun importText(bytes: ByteArray, title: String): Note {
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val rich = SpannableStringBuilder(text.replace("\r\n", "\n").replace('\r', '\n'))
        return Note(title = title.ifBlank { "Импортированная заметка" }, html = RichText.toHtml(rich))
    }

    fun importDocx(bytes: ByteArray, title: String): Note {
        val documentXml = ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var xml: ByteArray? = null
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "word/document.xml") {
                    xml = zip.readBytes()
                    break
                }
            }
            xml ?: throw IllegalArgumentException("В DOCX не найден основной текст документа")
        }

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Android's XML parser varies by OS version; enable each hardening
            // feature when supported without rejecting otherwise valid DOCX files.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val document = factory.newDocumentBuilder().parse(ByteArrayInputStream(documentXml))
        val paragraphNodes = document.getElementsByTagNameNS(WORD_NS, "p")
        val rich = SpannableStringBuilder()
        var nonEmptyParagraphs = 0
        var allParagraphsJustified = true

        for (paragraphIndex in 0 until paragraphNodes.length) {
            val paragraph = paragraphNodes.item(paragraphIndex) as? Element ?: continue
            val paragraphStart = rich.length
            val paragraphProperties = paragraph.directChild("pPr")
            val indent = paragraphProperties?.directChild("ind")
            val firstLineIndent = indent?.attribute("firstLine")?.toIntOrNull() ?: 0
            if (firstLineIndent > 0) rich.append("        ")

            val alignmentValue = paragraphProperties?.directChild("jc")?.attribute("val")?.lowercase().orEmpty()
            val alignment = when (alignmentValue) {
                "center" -> Layout.Alignment.ALIGN_CENTER
                "right", "end" -> Layout.Alignment.ALIGN_OPPOSITE
                else -> Layout.Alignment.ALIGN_NORMAL
            }
            val paragraphIsNonEmpty = paragraph.textContent.isNotBlank()
            if (paragraphIsNonEmpty) {
                nonEmptyParagraphs++
                if (alignmentValue != "both" && alignmentValue != "distribute") allParagraphsJustified = false
            }

            val paragraphChildren = paragraph.childNodes
            for (childIndex in 0 until paragraphChildren.length) {
                val child = paragraphChildren.item(childIndex) as? Element ?: continue
                when (child.localName ?: child.nodeName.substringAfter(':')) {
                    "r" -> appendRun(child, rich)
                    "hyperlink", "smartTag", "sdt" -> appendNestedRuns(child, rich)
                    "proofErr", "bookmarkStart", "bookmarkEnd", "pPr" -> Unit
                }
            }
            val paragraphContentEnd = rich.length
            if (paragraphIndex < paragraphNodes.length - 1) rich.append('\n')
            if (paragraphContentEnd > paragraphStart && alignment != Layout.Alignment.ALIGN_NORMAL && paragraphIsNonEmpty) {
                rich.setSpan(
                    AlignmentSpan.Standard(alignment),
                    paragraphStart,
                    rich.length,
                    Spannable.SPAN_PARAGRAPH
                )
            }
        }

        return Note(
            title = title.ifBlank { "Импортированный документ" },
            html = RichText.toHtml(rich),
            justified = nonEmptyParagraphs > 0 && allParagraphsJustified
        )
    }

    private fun appendNestedRuns(element: Element, target: SpannableStringBuilder) {
        val nodes = element.childNodes
        for (index in 0 until nodes.length) {
            val child = nodes.item(index) as? Element ?: continue
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "r" -> appendRun(child, target)
                else -> appendNestedRuns(child, target)
            }
        }
    }

    private fun appendRun(run: Element, target: SpannableStringBuilder) {
        val properties = run.directChild("rPr")
        val start = target.length
        val nodes = run.childNodes
        for (index in 0 until nodes.length) {
            val child = nodes.item(index) as? Element ?: continue
            when (child.localName ?: child.nodeName.substringAfter(':')) {
                "t", "delText", "instrText" -> target.append(child.textContent ?: "")
                "tab" -> target.append('\t')
                "br", "cr" -> target.append('\n')
            }
        }
        val end = target.length
        if (end <= start || properties == null) return

        val bold = properties.directChild("b")?.enabled() == true
        val italic = properties.directChild("i")?.enabled() == true
        val underline = properties.directChild("u")?.let { it.attribute("val") != "none" && it.enabled() } == true
        val strike = properties.directChild("strike")?.enabled() == true
        if (bold) target.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (italic) target.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (underline) target.setSpan(UnderlineSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (strike) target.setSpan(StrikethroughSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)

        properties.directChild("color")?.attribute("val")?.takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }?.let {
            target.setSpan(ForegroundColorSpan(Color.parseColor("#$it")), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val highlight = properties.directChild("highlight")?.attribute("val")?.let(::wordColor)
        val shading = properties.directChild("shd")?.attribute("fill")?.takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }
            ?.let { Color.parseColor("#$it") }
        (highlight ?: shading)?.let {
            target.setSpan(BackgroundColorSpan(it), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun wordColor(value: String): Int? = when (value.lowercase()) {
        "yellow" -> Color.YELLOW
        "green" -> Color.GREEN
        "cyan" -> Color.CYAN
        "magenta" -> Color.MAGENTA
        "red" -> Color.RED
        "blue" -> Color.BLUE
        "darkblue" -> Color.rgb(0, 0, 139)
        "darkcyan" -> Color.rgb(0, 139, 139)
        "darkgreen" -> Color.rgb(0, 100, 0)
        "darkmagenta" -> Color.rgb(139, 0, 139)
        "darkred" -> Color.rgb(139, 0, 0)
        "darkyellow" -> Color.rgb(128, 128, 0)
        "lightgray" -> Color.LTGRAY
        "darkgray" -> Color.DKGRAY
        "black" -> Color.BLACK
        "white" -> Color.WHITE
        "none" -> null
        else -> null
    }

    private fun Element.enabled(): Boolean {
        val value = attribute("val").lowercase()
        return value.isBlank() || (value != "0" && value != "false" && value != "off" && value != "no")
    }

    private fun Element.attribute(local: String): String {
        val value = getAttributeNS(WORD_NS, local)
        return if (value.isNotBlank()) value else getAttribute("w:$local")
    }

    private fun Element.directChild(local: String): Element? {
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val child = nodes.item(i) as? Element ?: continue
            if ((child.localName ?: child.nodeName.substringAfter(':')) == local) return child
        }
        return null
    }

    private fun folderToJson(folder: Folder): JSONObject = JSONObject()
        .put("name", folder.name)
        .put("notes", JSONArray().also { notes -> folder.notes.forEach { notes.put(noteToJson(it)) } })

    private fun noteToJson(note: Note): JSONObject = JSONObject()
        .put("title", note.title)
        .put("html", note.html)
        .put("justified", note.justified)
        .put("lastEditedAt", note.lastEditedAt)
        .put("history", JSONArray().also { versions ->
            note.history.forEach { version ->
                versions.put(JSONObject()
                    .put("title", version.title)
                    .put("noteTitle", version.noteTitle)
                    .put("html", version.html)
                    .put("justified", version.justified)
                    .put("createdAt", version.createdAt))
            }
        })

    private fun parseFolder(json: JSONObject): Folder {
        val notesJson = json.optJSONArray("notes") ?: JSONArray()
        val notes = mutableListOf<Note>()
        for (index in 0 until notesJson.length()) {
            val noteJson = notesJson.optJSONObject(index) ?: continue
            notes.add(parseNote(noteJson))
        }
        return Folder(name = json.optString("name", "Импортированная папка"), notes = notes)
    }

    private fun parseNote(json: JSONObject): Note {
        val note = Note(
            title = json.optString("title", "Импортированная заметка"),
            html = json.optString("html", ""),
            justified = json.optBoolean("justified", false),
            lastEditedAt = json.optLong("lastEditedAt", System.currentTimeMillis())
        )
        val history = json.optJSONArray("history") ?: JSONArray()
        for (index in 0 until history.length()) {
            val version = history.optJSONObject(index) ?: continue
            note.history.add(NoteVersion(
                title = version.optString("title", "Версия ${index + 1}"),
                noteTitle = version.optString("noteTitle", note.title),
                html = version.optString("html", ""),
                justified = version.optBoolean("justified", false),
                createdAt = version.optLong("createdAt", System.currentTimeMillis())
            ))
        }
        return note
    }
}
