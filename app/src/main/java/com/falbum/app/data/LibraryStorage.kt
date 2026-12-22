package com.falbum.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class LibraryStorage(context: Context) {
    private val dataFile = File(context.filesDir, "f-album-library.json")
    private val preferences = context.getSharedPreferences("f-album-settings", Context.MODE_PRIVATE)

    fun load(): Library {
        if (!dataFile.exists()) return Library()
        return try {
            val root = JSONObject(dataFile.readText(Charsets.UTF_8))
            val folders = mutableListOf<Folder>()
            val foldersJson = root.optJSONArray("folders") ?: JSONArray()
            for (i in 0 until foldersJson.length()) {
                foldersJson.optJSONObject(i)?.let { folders.add(parseFolder(it)) }
            }
            val trash = mutableListOf<TrashEntry>()
            val trashJson = root.optJSONArray("trash") ?: JSONArray()
            for (i in 0 until trashJson.length()) {
                trashJson.optJSONObject(i)?.let { trash.add(parseTrashEntry(it)) }
            }
            Library(folders, trash).also { pruneExpiredTrash(it) }
        } catch (_: Exception) {
            // A damaged data file should not prevent the app from opening.
            Library()
        }
    }

    fun save(library: Library) {
        pruneExpiredTrash(library)
        val root = JSONObject()
        val foldersJson = JSONArray()
        library.folders.forEach { foldersJson.put(folderToJson(it)) }
        val trashJson = JSONArray()
        library.trash.forEach { trashJson.put(trashEntryToJson(it)) }
        root.put("folders", foldersJson)
        root.put("trash", trashJson)

        val tempFile = File(dataFile.parentFile, dataFile.name + ".tmp")
        tempFile.writeText(root.toString(), Charsets.UTF_8)
        if (!tempFile.renameTo(dataFile)) {
            dataFile.writeText(root.toString(), Charsets.UTF_8)
            tempFile.delete()
        }
    }

    private fun pruneExpiredTrash(library: Library) {
        val cutoff = System.currentTimeMillis() - TRASH_RETENTION_MS
        library.trash.removeAll { it.deletedAt < cutoff }
    }

    fun isDarkTheme(): Boolean = preferences.getBoolean("dark_theme", false)
    fun setDarkTheme(enabled: Boolean) { preferences.edit().putBoolean("dark_theme", enabled).apply() }
    fun isAutoIndentEnabled(): Boolean = preferences.getBoolean("auto_indent", true)
    fun setAutoIndentEnabled(enabled: Boolean) { preferences.edit().putBoolean("auto_indent", enabled).apply() }
    fun isToolbarAtBottom(): Boolean = preferences.getBoolean("toolbar_bottom", false)
    fun setToolbarAtBottom(enabled: Boolean) { preferences.edit().putBoolean("toolbar_bottom", enabled).apply() }

    private fun folderToJson(folder: Folder): JSONObject = JSONObject()
        .put("id", folder.id)
        .put("name", folder.name)
        .put("notes", JSONArray().also { array -> folder.notes.forEach { array.put(noteToJson(it)) } })

    private fun noteToJson(note: Note): JSONObject = JSONObject()
        .put("id", note.id)
        .put("title", note.title)
        .put("html", note.html)
        .put("justified", note.justified)
        .put("lastEditedAt", note.lastEditedAt)
        .put("history", JSONArray().also { array -> note.history.forEach { array.put(versionToJson(it)) } })

    private fun versionToJson(version: NoteVersion): JSONObject = JSONObject()
        .put("id", version.id)
        .put("title", version.title)
        .put("noteTitle", version.noteTitle)
        .put("html", version.html)
        .put("justified", version.justified)
        .put("createdAt", version.createdAt)

    private fun trashEntryToJson(entry: TrashEntry): JSONObject = JSONObject()
        .put("id", entry.id)
        .put("kind", entry.kind)
        .put("deletedAt", entry.deletedAt)
        .put("folderId", entry.folderId)
        .put("folderName", entry.folderName)
        .put("folder", entry.folder?.let { folderToJson(it) } ?: JSONObject.NULL)
        .put("note", entry.note?.let { noteToJson(it) } ?: JSONObject.NULL)
        .put("version", entry.version?.let { versionToJson(it) } ?: JSONObject.NULL)

    private fun parseFolder(json: JSONObject): Folder {
        val folder = Folder(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = json.optString("name", "Без названия")
        )
        val notes = json.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until notes.length()) notes.optJSONObject(i)?.let { folder.notes.add(parseNote(it)) }
        return folder
    }

    private fun parseNote(json: JSONObject): Note {
        val note = Note(
            id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
            title = json.optString("title", "Без названия"),
            html = json.optString("html", ""),
            justified = json.optBoolean("justified", false),
            lastEditedAt = json.optLong("lastEditedAt", 0L)
        )
        val history = json.optJSONArray("history") ?: JSONArray()
        for (i in 0 until history.length()) history.optJSONObject(i)?.let { note.history.add(parseVersion(it, note.title, i)) }
        return note
    }

    private fun parseVersion(json: JSONObject, fallbackNoteTitle: String, index: Int): NoteVersion = NoteVersion(
        id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
        title = json.optString("title", "Версия ${index + 1}"),
        noteTitle = json.optString("noteTitle", fallbackNoteTitle),
        html = json.optString("html", ""),
        justified = json.optBoolean("justified", false),
        createdAt = json.optLong("createdAt", System.currentTimeMillis())
    )

    private fun parseTrashEntry(json: JSONObject): TrashEntry = TrashEntry(
        id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
        kind = json.optString("kind", "note"),
        deletedAt = json.optLong("deletedAt", System.currentTimeMillis()),
        folderId = json.optString("folderId"),
        folderName = json.optString("folderName"),
        folder = json.optJSONObject("folder")?.let { parseFolder(it) },
        note = json.optJSONObject("note")?.let { parseNote(it) },
        version = json.optJSONObject("version")?.let { parseVersion(it, json.optString("folderName"), 0) }
    )

    companion object {
        private const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
    }
}
