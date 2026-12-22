package com.falbum.app.data

import java.util.UUID

data class NoteVersion(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "Версия 1",
    var noteTitle: String = "",
    var html: String = "",
    var justified: Boolean = false,
    var createdAt: Long = System.currentTimeMillis()
)

data class Note(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "Новая заметка",
    var html: String = "",
    var justified: Boolean = false,
    var lastEditedAt: Long = System.currentTimeMillis(),
    val history: MutableList<NoteVersion> = mutableListOf()
)

data class Folder(
    var id: String = UUID.randomUUID().toString(),
    var name: String = "Новая папка",
    val notes: MutableList<Note> = mutableListOf()
)

data class TrashEntry(
    var id: String = UUID.randomUUID().toString(),
    /** folder, note, or version */
    var kind: String = "note",
    var deletedAt: Long = System.currentTimeMillis(),
    var folderId: String = "",
    var folderName: String = "",
    var folder: Folder? = null,
    var note: Note? = null,
    var version: NoteVersion? = null
)

data class Library(
    val folders: MutableList<Folder> = mutableListOf(),
    val trash: MutableList<TrashEntry> = mutableListOf()
)
