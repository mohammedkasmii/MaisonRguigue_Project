package com.maisonrguig.app.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException

/** Where automatic backups go: a folder outside the app, so an uninstall does not remove them. */
interface BackupFolder {
    fun names(): List<String>

    /** Writes a new file and returns what was really stored, read back from the folder. */
    fun write(name: String, bytes: ByteArray): ByteArray

    fun delete(name: String)
}

/** A folder the staff chose with Android's own picker (tablet storage, USB key, SD card…). */
class DocumentTreeFolder(context: Context, private val tree: Uri) : BackupFolder {
    private val resolver = context.contentResolver
    private val rootId = DocumentsContract.getTreeDocumentId(tree)

    private fun files(): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        val columns =
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("Folder unavailable")
        return cursor.use {
            buildMap {
                while (it.moveToNext()) {
                    put(it.getString(1), DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)))
                }
            }
        }
    }

    override fun names(): List<String> = files().keys.toList()

    override fun write(name: String, bytes: ByteArray): ByteArray {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val file =
            DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name)
                ?: throw IOException("File not created")
        try {
            (resolver.openOutputStream(file, "wt") ?: throw IOException("File not writable")).use { it.write(bytes) }
            return (resolver.openInputStream(file) ?: throw IOException("File not readable")).use { it.readBytes() }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, file) }
            throw e
        }
    }

    override fun delete(name: String) {
        files()[name]?.let { DocumentsContract.deleteDocument(resolver, it) }
    }
}
