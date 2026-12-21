package com.maisonrguig.app.data

import android.content.Context
import com.maisonrguig.app.data.local.DirectoryDao
import com.maisonrguig.app.data.local.StaffEntity
import com.maisonrguig.app.domain.PinHashes
import com.maisonrguig.app.domain.StaffMember
import com.maisonrguig.app.domain.StaffRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Clock

sealed interface UnlockResult {
    data class Unlocked(val staff: StaffMember) : UnlockResult

    data class Refused(val message: String) : UnlockResult
}

/** Failed PIN attempts for one person. Kept across app restarts so closing the app does not reset them. */
data class UnlockAttempts(val consecutiveFailures: Int = 0, val lockedUntilEpochMs: Long = 0)

interface UnlockAttemptStore {
    fun load(staffId: String): UnlockAttempts

    fun save(staffId: String, attempts: UnlockAttempts)
}

class MemoryUnlockAttemptStore : UnlockAttemptStore {
    private val attempts = mutableMapOf<String, UnlockAttempts>()

    override fun load(staffId: String) = attempts[staffId] ?: UnlockAttempts()

    override fun save(staffId: String, attempts: UnlockAttempts) {
        this.attempts[staffId] = attempts
    }
}

/** App-private storage; backups are disabled in the manifest. */
class PreferencesUnlockAttemptStore(context: Context) : UnlockAttemptStore {
    private val preferences = context.applicationContext.getSharedPreferences("staff_unlock_attempts", Context.MODE_PRIVATE)

    override fun load(staffId: String) =
        UnlockAttempts(preferences.getInt("$staffId.failures", 0), preferences.getLong("$staffId.lockedUntil", 0))

    override fun save(staffId: String, attempts: UnlockAttempts) {
        preferences.edit()
            .putInt("$staffId.failures", attempts.consecutiveFailures)
            .putLong("$staffId.lockedUntil", attempts.lockedUntilEpochMs)
            .commit()
    }
}

/**
 * Who is using this shared tablet right now. Kept in memory only: after a restart, staff enter their
 * PIN again. PINs are checked offline against the downloaded directory; the server still re-checks
 * each person's role and active status when their commands arrive.
 */
class StaffSession(
    private val directory: DirectoryDao,
    private val attempts: UnlockAttemptStore = MemoryUnlockAttemptStore(),
    private val clock: Clock = Clock.systemUTC(),
) {
    private val _current = MutableStateFlow<StaffMember?>(null)
    val current: StateFlow<StaffMember?> = _current.asStateFlow()

    /** Everyone listed, for attribution; only people with a PIN hash can sign in on this tablet. */
    fun observeDirectory(): Flow<List<StaffMember>> = directory.observeStaff().map { rows -> rows.map { it.toMember() } }

    suspend fun unlock(staffId: String, pin: String): UnlockResult {
        val now = clock.millis()
        val previous = attempts.load(staffId)
        if (now < previous.lockedUntilEpochMs) {
            val seconds = (previous.lockedUntilEpochMs - now + 999) / 1000
            return UnlockResult.Refused("Trop d'essais. Réessayez dans $seconds s.")
        }
        val person = directory.staff(staffId)?.toMember() ?: return UnlockResult.Refused("Personne inconnue sur cette tablette.")
        if (!person.active) return UnlockResult.Refused("Ce compte est désactivé.")
        val hash = person.pinHash ?: return UnlockResult.Refused("Cette personne ne peut pas se connecter sur cette tablette.")
        if (!PinHashes.isWellFormedPin(pin)) {
            return UnlockResult.Refused("Le code PIN comporte ${PinHashes.MIN_LENGTH} à ${PinHashes.MAX_LENGTH} chiffres.")
        }
        // PBKDF2 takes a noticeable moment on older tablets; keep it off the main thread.
        val matches = withContext(Dispatchers.Default) { PinHashes.verify(pin, hash) }
        if (!matches) {
            val failures = previous.consecutiveFailures + 1
            if (failures % ATTEMPTS_PER_PAUSE == 0) {
                // 30 s after 5 failures, then 1, 2, 4… minutes, at most 15 minutes.
                val pauses = failures / ATTEMPTS_PER_PAUSE
                val pauseMs = minOf(FIRST_PAUSE_MS shl minOf(pauses - 1, 5), MAX_PAUSE_MS)
                attempts.save(staffId, UnlockAttempts(failures, now + pauseMs))
                return UnlockResult.Refused("Code PIN incorrect. Trop d'essais : attendez ${pauseMs / 1000} secondes.")
            }
            attempts.save(staffId, UnlockAttempts(failures, 0))
            return UnlockResult.Refused("Code PIN incorrect.")
        }
        attempts.save(staffId, UnlockAttempts())
        _current.value = person
        return UnlockResult.Unlocked(person)
    }

    fun lock() {
        _current.value = null
    }

    private companion object {
        const val ATTEMPTS_PER_PAUSE = 5
        const val FIRST_PAUSE_MS = 30_000L
        const val MAX_PAUSE_MS = 15 * 60_000L
    }
}

internal fun StaffEntity.toMember() =
    StaffMember(
        id = id,
        displayName = displayName,
        active = active,
        roles = roles.split(',').mapNotNull { StaffRole.fromWire(it.trim()) }.toSet(),
        teamCodes = teamCodes.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        pinHash = pinHash,
    )
