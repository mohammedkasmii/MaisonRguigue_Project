package com.maisonrguig.app.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maisonrguig.app.orders.ContactInput
import com.maisonrguig.app.orders.DAY
import com.maisonrguig.app.orders.DataSnapshot
import com.maisonrguig.app.orders.MaisonDatabase
import com.maisonrguig.app.orders.OrderRepository
import com.maisonrguig.app.orders.SALMA
import com.maisonrguig.app.orders.TestClock
import com.maisonrguig.app.orders.UserMessageException
import com.maisonrguig.app.orders.UsualOrderInput
import com.maisonrguig.app.orders.draft
import com.maisonrguig.app.orders.memoryDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class BackupTest {
    private val clock = TestClock()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val databases = mutableListOf<MaisonDatabase>()

    private class FakeFolder : BackupFolder {
        val files = mutableMapOf<String, ByteArray>()
        var unavailable = false
        var truncates = false

        override fun names() = files.keys.toList()

        override fun write(name: String, bytes: ByteArray): ByteArray {
            if (unavailable) throw IOException("USB key removed")
            val stored = if (truncates) bytes.copyOf(bytes.size / 2) else bytes
            files[name] = stored
            return stored
        }

        override fun delete(name: String) {
            files.remove(name)
        }
    }

    private inner class Tablet(name: String) {
        val repository = OrderRepository(memoryDatabase().also { databases += it }, clock::clock)
        val folder = FakeFolder()
        val store = BackupStatusStore(context)
        val safety = File(context.filesDir, "$name.mrbackup")
        val backups = BackupManager(repository, store, safety, "test", { folder }, clock::clock)
    }

    @After fun close() = databases.forEach { it.close() }

    private suspend fun fill(repository: OrderRepository) {
        val first = repository.createIndividual(SALMA, draft(), null, "a")
        repository.createIndividual(ContactInput(), draft("Tarte", "90"), first.clientId, "b")
        val cafe = repository.saveCafe(null, "Café Atlas", "0600000051", "20 croissants", "160")
        val usual = repository.createUsual(DAY, listOf(UsualOrderInput(cafe, "25 croissants", "180"))).single()
        val extra = repository.createExtra(cafe, "10 brioches", "55", "c")
        repository.markCollected(usual.id)
        repository.cancel(first.id)
        repository.deleteOrder(extra.id)
    }

    private suspend fun assertRefused(message: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: UserMessageException) {
            assertEquals(message, e.message)
            return
        }
        fail("Expected: $message")
    }

    @Test
    fun aLostTabletIsRebuiltExactlyOnANewOne() = runBlocking {
        val old = Tablet("old")
        fill(old.repository)
        val file = old.backups.create()

        val new = Tablet("new")
        val content = new.backups.read(file)
        assertEquals(3, content.manifest.orders)
        assertEquals(4L, content.manifest.lastOrderNumber)
        new.backups.restore(content)
        assertEquals(old.repository.exportAll(), new.repository.exportAll())
        val next = new.repository.createIndividual(ContactInput("Tazi", "Inès", "0600000002"), draft(), null, "d")
        assertEquals("the deleted number 4 is not given again", 5L, next.id)
    }

    @Test
    fun damagedOrForeignFilesAreRefusedAndChangeNothing() = runBlocking {
        val tablet = Tablet("damaged")
        fill(tablet.repository)
        val before = tablet.repository.exportAll()
        val good = tablet.backups.create()
        assertRefused(BackupCodec.NOT_A_BACKUP) { tablet.backups.read("Bonjour".toByteArray()) }
        assertRefused(BackupCodec.NOT_A_BACKUP) { tablet.backups.read(ByteArray(0)) }
        assertRefused(BackupCodec.DAMAGED) { tablet.backups.read(good.copyOf(good.size * 2 / 3)) }
        val flipped = good.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        assertRefused(BackupCodec.DAMAGED) { tablet.backups.read(flipped) }
        assertEquals(before, tablet.repository.exportAll())
    }

    @Test
    fun incoherentRecordsAreRefused() = runBlocking {
        val tablet = Tablet("incoherent")
        fill(tablet.repository)
        val data = tablet.repository.exportAll()
        fun file(snapshot: DataSnapshot) = BackupCodec.encode(snapshot, 0, "test")
        assertNotNull(tablet.backups.read(file(data)))
        listOf(
            data.copy(clients = emptyList()),
            data.copy(orders = data.orders + data.orders.first()),
            data.copy(orders = data.orders.map { it.copy(dateRecuperation = "hier") }),
            data.copy(orders = data.orders.map { it.copy(prixCentimes = -1) }),
            data.copy(orders = data.orders.map { it.copy(cleHabituelle = null) }),
            data.copy(sequences = data.sequences + ("commandes" to 1L)),
            data.copy(sequences = data.sequences + ("commandes" to Long.MAX_VALUE)),
            data.copy(sequences = data.sequences + ("autre" to 1L)),
        ).forEach { broken -> assertRefused(BackupCodec.DAMAGED) { tablet.backups.read(file(broken)) } }
    }

    @Test
    fun oversizedOrUnexpectedEntriesAreRefusedWhileReading() {
        fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                }
            }
            return out.toByteArray()
        }
        fun refusal(file: ByteArray) = runCatching { BackupCodec.decode(file) }.exceptionOrNull()?.message
        assertEquals(BackupCodec.DAMAGED, refusal(zip("manifest.json" to ByteArray(20_000))))
        assertNull(ByteArray(11).inputStream().readAtMost(10))
        assertEquals(10, ByteArray(10).inputStream().readAtMost(10)!!.size)
        assertEquals(BackupCodec.NOT_A_BACKUP, refusal(zip("autre.bin" to ByteArray(10))))
    }

    @Test
    fun theHighestRestorableCounterStillAllowsNewBackups() = runBlocking {
        val tablet = Tablet("ceiling")
        fill(tablet.repository)
        val data = tablet.repository.exportAll()
        fun file(counter: Long) = BackupCodec.encode(data.copy(sequences = data.sequences + ("commandes" to counter)), 0, "test")
        assertRefused(BackupCodec.DAMAGED) { tablet.backups.read(file(500_000_001)) }
        tablet.backups.restore(tablet.backups.read(file(500_000_000)))
        val next = tablet.repository.createIndividual(ContactInput("Tazi", "Inès", "0600000002"), draft(), null, "z")
        assertEquals(500_000_001L, next.id)
        tablet.backups.useFolder("content://dossier")
        assertTrue(tablet.backups.backUpAutomatically(force = true))
        // Undoing also forgets the absurd counter, so good backups stay restorable.
        tablet.backups.undoRestore()
        assertEquals(4L, tablet.repository.exportAll().sequences["commandes"])
    }

    @Test
    fun aRestoreCanBeUndone() = runBlocking {
        val source = Tablet("source")
        fill(source.repository)
        val tablet = Tablet("undo")
        tablet.repository.createIndividual(ContactInput("Tazi", "Inès", "0600000002"), draft(), null, "x")
        val before = tablet.repository.exportAll()
        assertFalse(tablet.backups.canUndoRestore())
        tablet.backups.restore(tablet.backups.read(source.backups.create()))
        assertEquals(3, tablet.repository.exportAll().orders.size)
        assertTrue(tablet.backups.canUndoRestore())
        tablet.backups.undoRestore()
        assertEquals(before.orders, tablet.repository.exportAll().orders)
        assertEquals(before.clients, tablet.repository.exportAll().clients)
    }

    @Test
    fun automaticBackupsRunOnlyWhenSomethingChanged() = runBlocking {
        val tablet = Tablet("auto")
        fill(tablet.repository)
        assertFalse("no folder chosen", tablet.backups.backUpAutomatically())
        tablet.backups.useFolder("content://dossier")
        assertTrue(tablet.backups.backUpAutomatically())
        assertEquals(setOf("MaisonRguig_auto_2026-12-25_10-35-00.mrbackup"), tablet.folder.files.keys)
        clock.now = clock.now.plusHours(5)
        assertFalse("nothing new", tablet.backups.backUpAutomatically())
        tablet.repository.reopen(1)
        assertTrue(tablet.backups.backUpAutomatically())
        tablet.repository.cancel(1)
        clock.now = clock.now.plusMinutes(5)
        assertFalse("too soon", tablet.backups.backUpAutomatically())
        assertTrue("on request", tablet.backups.backUpAutomatically(force = true))
        assertEquals(tablet.repository.exportAll(), tablet.backups.read(tablet.folder.files.values.last()).data)
    }

    @Test
    fun aFailedBackupIsReportedAndRetried() = runBlocking {
        val tablet = Tablet("failed")
        fill(tablet.repository)
        tablet.backups.useFolder("content://usb")
        tablet.folder.unavailable = true
        assertFalse(tablet.backups.backUpAutomatically())
        assertEquals("Le dossier de sauvegarde est inaccessible.", tablet.backups.status.value.problem)
        assertNull(tablet.backups.status.value.lastSuccessAt)
        tablet.folder.unavailable = false
        tablet.folder.truncates = true
        assertFalse("a truncated copy is not a backup", tablet.backups.backUpAutomatically())
        tablet.folder.truncates = false
        clock.now = clock.now.plusSeconds(10)
        assertTrue(tablet.backups.backUpAutomatically())
        assertNull(tablet.backups.status.value.problem)
    }

    @Test
    fun anEmptyTabletNeverPushesOutGoodBackups() = runBlocking {
        val tablet = Tablet("empty")
        tablet.backups.useFolder("content://dossier")
        assertFalse(tablet.backups.backUpAutomatically(force = true))
        assertEquals(0, tablet.folder.files.size)
    }

    @Test
    fun cleaningKeepsNewestAndOnePerDayAndForeignFiles() {
        val start = DAY.atTime(8, 0)
        val names = (0 until 45).flatMap { day -> listOf(0L, 3L, 9L).map { BackupManager.automaticName(start.minusDays(day.toLong()).plusHours(it)) } }
        val manual = BackupManager.manualName(start.minusYears(1))
        val removed = BackupManager.obsolete(names + manual + "photo.jpg")
        val kept = names - removed.toSet()
        assertFalse(manual in removed || "photo.jpg" in removed)
        assertTrue(names.take(3).all { it in kept })
        assertTrue(BackupManager.automaticName(start.minusDays(29).plusHours(9)) in kept)
        assertFalse(BackupManager.automaticName(start.minusDays(31).plusHours(9)) in kept)
        assertEquals(33, kept.size)
    }

    @Test
    fun theHomeScreenWarnsWhenTheOnlyCopyIsAtRisk() {
        val now = clock.instant
        val ok = BackupStatus("x", now.toEpochMilli(), 4, null)
        assertNull(BackupManager.warning(BackupStatus(), 0, hasOrders = false, now))
        assertTrue(BackupManager.warning(BackupStatus(), 4, hasOrders = true, now)!!.startsWith("Aucune sauvegarde"))
        assertNull(BackupManager.warning(ok, 9, hasOrders = true, now))
        assertNotNull(BackupManager.warning(ok, 9, hasOrders = true, now.plusSeconds(90_000)))
        assertNull("nothing new to protect", BackupManager.warning(ok, 4, hasOrders = true, now.plusSeconds(90_000)))
        assertNotNull(BackupManager.warning(ok.copy(problem = "x"), 4, hasOrders = true, now))
    }
}
