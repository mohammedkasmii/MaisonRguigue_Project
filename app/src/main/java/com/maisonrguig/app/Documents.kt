package com.maisonrguig.app

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.maisonrguig.app.backup.BackupCodec
import com.maisonrguig.app.backup.readAtMost
import com.maisonrguig.app.orders.UserMessageException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Files the staff picked with Android's own file picker. */
class Documents(private val resolver: ContentResolver) {
    /** Writes the file and checks it by reading it back. An incomplete file is removed. */
    suspend fun write(uri: Uri, bytes: ByteArray) =
        withContext(Dispatchers.IO) {
            try {
                (resolver.openOutputStream(uri, "wt") ?: throw IOException()).use { it.write(bytes) }
                if (!readBytes(uri).contentEquals(bytes)) throw IOException()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                throw UserMessageException("Le fichier n’a pas pu être enregistré. Choisissez un autre emplacement.", e)
            }
        }

    suspend fun read(uri: Uri): ByteArray =
        withContext(Dispatchers.IO) {
            try {
                (resolver.openInputStream(uri) ?: throw IOException()).use { it.readAtMost(BackupCodec.MAX_DATA_BYTES) }
                    ?: throw IOException()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw UserMessageException("Ce fichier ne peut pas être lu.", e)
            }
        }

    private fun readBytes(uri: Uri): ByteArray =
        (resolver.openInputStream(uri) ?: throw IOException()).use { it.readBytes() }

    /** The name Android really used, for example « Commande_42 (1).xlsx ». */
    suspend fun name(uri: Uri, fallback: String): String =
        withContext(Dispatchers.IO) {
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull() ?: fallback
        }

    /** Keeps access to the backup folder after the app or the tablet restarts. */
    fun keepAccess(tree: Uri) {
        try {
            resolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: SecurityException) {
            throw UserMessageException("Ce dossier ne permet pas les sauvegardes automatiques. Choisissez-en un autre.", e)
        }
    }

    fun folderName(tree: String): String =
        runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(tree)).substringAfter(':').ifEmpty { "Dossier principal" } }
            .getOrDefault("Dossier choisi")
}
