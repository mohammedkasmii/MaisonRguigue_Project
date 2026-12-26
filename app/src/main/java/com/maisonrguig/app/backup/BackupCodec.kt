package com.maisonrguig.app.backup

import com.maisonrguig.app.orders.DataSnapshot
import com.maisonrguig.app.orders.UserMessageException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Read before the data: says what the file is and proves that it is complete. */
@Serializable
data class BackupManifest(
    val application: String,
    val format: Int,
    val createdAt: Long,
    val appVersion: String,
    val clients: Int,
    val cafes: Int,
    val orders: Int,
    val lastOrderNumber: Long,
    val sha256: String,
)

data class BackupContent(val manifest: BackupManifest, val data: DataSnapshot)

/** Reads everything, or returns null as soon as there is more than [limit] bytes. */
fun InputStream.readAtMost(limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > limit) return null
        out.write(buffer, 0, read)
    }
}

/**
 * A backup is a zip with manifest.json and donnees.json. It holds records, not a copy of the
 * database file, so a later version of the app can still read it.
 */
object BackupCodec {
    const val EXTENSION = "mrbackup"
    const val FORMAT = 1
    private const val APPLICATION = "maison-rguig-commandes"
    private const val MANIFEST = "manifest.json"
    private const val DATA = "donnees.json"
    // Decades of orders fit in this; the tablet's memory must never be filled by a crafted file.
    const val MAX_DATA_BYTES = 48 * 1024 * 1024
    private const val MAX_MANIFEST_BYTES = 16 * 1024

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun encode(data: DataSnapshot, createdAt: Long, appVersion: String): ByteArray {
        val body = json.encodeToString(DataSnapshot.serializer(), data).toByteArray(Charsets.UTF_8)
        val manifest =
            BackupManifest(
                application = APPLICATION,
                format = FORMAT,
                createdAt = createdAt,
                appVersion = appVersion,
                clients = data.clients.size,
                cafes = data.cafes.size,
                orders = data.orders.size,
                lastOrderNumber = data.sequences["commandes"] ?: 0,
                sha256 = sha256(body),
            )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST))
            zip.write(json.encodeToString(BackupManifest.serializer(), manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(DATA))
            zip.write(body)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** Refuses anything that is not a complete, coherent backup. Nothing is changed on the tablet here. */
    fun decode(bytes: ByteArray): BackupContent {
        val parts = readParts(bytes)
        val manifestBytes = parts[MANIFEST] ?: throw UserMessageException(NOT_A_BACKUP)
        try {
            val manifest = json.decodeFromString(BackupManifest.serializer(), manifestBytes.toString(Charsets.UTF_8))
            if (manifest.application != APPLICATION) throw UserMessageException(NOT_A_BACKUP)
            if (manifest.format > FORMAT) {
                throw UserMessageException("Cette sauvegarde vient d’une version plus récente. Mettez d’abord l’application à jour.")
            }
            val body = parts[DATA] ?: throw UserMessageException(DAMAGED)
            if (sha256(body) != manifest.sha256) throw UserMessageException(DAMAGED)
            val data = json.decodeFromString(DataSnapshot.serializer(), body.toString(Charsets.UTF_8))
            val counted =
                manifest.clients == data.clients.size && manifest.cafes == data.cafes.size &&
                    manifest.orders == data.orders.size && manifest.lastOrderNumber == (data.sequences["commandes"] ?: 0)
            if (!counted || !data.isConsistent()) throw UserMessageException(DAMAGED)
            return BackupContent(manifest, data)
        } catch (_: SerializationException) {
            // The original message can quote customer data, so it is dropped.
            throw UserMessageException(DAMAGED)
        } catch (_: IllegalArgumentException) {
            throw UserMessageException(DAMAGED)
        }
    }

    private fun readParts(bytes: ByteArray): Map<String, ByteArray> =
        try {
            buildMap {
                ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                    generateSequence { zip.nextEntry }.forEach { entry ->
                        val limit =
                            when (entry.name) {
                                MANIFEST -> MAX_MANIFEST_BYTES
                                DATA -> MAX_DATA_BYTES
                                else -> throw UserMessageException(NOT_A_BACKUP)
                            }
                        if (entry.name in this) throw UserMessageException(DAMAGED)
                        put(entry.name, zip.readAtMost(limit) ?: throw UserMessageException(DAMAGED))
                    }
                }
            }
        } catch (_: IOException) {
            throw UserMessageException(DAMAGED)
        }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    const val NOT_A_BACKUP = "Ce fichier n’est pas une sauvegarde Maison Rguig."
    const val DAMAGED = "Cette sauvegarde est incomplète ou endommagée. Vos données actuelles n’ont pas été modifiées."
}
