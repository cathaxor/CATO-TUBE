package com.cathaxor.catotube

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.FileNotFoundException

internal const val DEFAULT_DOWNLOAD_FOLDER = "Downloads / CATO-TUBE"

internal class MediaStorage(private val context: Context) {
    private val resolver = context.contentResolver
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val folderUri get() = settings.getString("downloadFolder", null)
    val folderLabel get() = settings.getString("downloadFolderName", null) ?: DEFAULT_DOWNLOAD_FOLDER

    fun chooseFolder(uri: Uri, flags: Int) {
        require(DocumentsContract.isTreeUri(uri)) { "Choose a folder using the Android file picker." }
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        require(flags and access == access) { "This folder did not grant read and write access." }
        resolver.takePersistableUriPermission(uri, access)
        val document = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val label = resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
        settings.edit().putString("downloadFolder", uri.toString())
            .putString("downloadFolderName", label?.takeIf(String::isNotBlank) ?: "Custom folder").apply()
    }

    fun useDefault() {
        settings.edit().remove("downloadFolder").remove("downloadFolderName").apply()
    }

    fun publish(
        source: File,
        name: String,
        mime: String,
        targetFolder: String?,
        subfolders: List<String> = emptyList(),
        checkRunning: () -> Unit = {},
    ): Uri {
        checkRunning()
        val tree = targetFolder?.let(Uri::parse)
        val uri = if (tree == null) {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH,
                    (listOf(Environment.DIRECTORY_DOWNLOADS, "CATO-TUBE") + subfolders).joinToString("/"))
                put(MediaStore.Downloads.IS_PENDING, 1)
            }) ?: error("Could not save to Downloads / CATO-TUBE.")
        } else {
            check(resolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }) {
                "Custom folder access expired. Choose a folder again in Settings, then retry."
            }
            var parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            for (folder in subfolders) parent = findOrCreateFolder(tree, parent, folder)
            DocumentsContract.createDocument(resolver, parent, mime, name)
                ?: error("Could not create a file in the chosen folder.")
        }
        try {
            val destination = resolver.openOutputStream(uri, "w") ?: error("Could not open the new file.")
            destination.use { output ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        checkRunning()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            checkRunning()
            if (tree == null) {
                check(resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }, null, null) == 1) { "Could not finish saving the file." }
            }
            return uri
        } catch (failure: Exception) {
            runCatching { delete(uri) }
            throw failure
        }
    }

    fun delete(uri: Uri): Boolean {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT)
        return try {
            when {
                DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(resolver, uri)
                uri.authority == MediaStore.AUTHORITY -> resolver.delete(uri, null, null) == 1 ||
                    resolver.query(uri, arrayOf(MediaStore.Downloads._ID), null, null, null)
                        ?.use { !it.moveToFirst() } == true
                else -> false
            }
        } catch (_: FileNotFoundException) {
            true
        }
    }

    private fun findOrCreateFolder(tree: Uri, parent: Uri, name: String): Uri {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val directoryType = DocumentsContract.Document.MIME_TYPE_DIR
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null)?.use { rows ->
            while (rows.moveToNext()) {
                if (rows.getString(1) == name && rows.getString(2) == directoryType) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0))
                }
            }
        }
        return DocumentsContract.createDocument(resolver, parent, directoryType, name)
            ?: error("Could not create the torrent folder.")
    }
}
