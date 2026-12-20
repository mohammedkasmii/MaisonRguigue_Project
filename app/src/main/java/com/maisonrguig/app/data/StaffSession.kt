package com.maisonrguig.app.data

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

/**
 * Who is using this shared tablet right now. Kept in memory only: after a restart, staff enter their
 * PIN again. PINs are checked offline against the downloaded directory; the server still re-checks
 * each person's role and active status when their commands arrive.
 */
class StaffSession(
    private val directory: DirectoryDao,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val _current = MutableStateFlow<StaffMember?>(null)
    val current: StateFlow<StaffMember?> = _current.asStateFlow()

    private var failedAttempts = 0
    private var lockedUntilEpochMs = 0L

    /** Everyone listed, for attribution; only people with a PIN hash can sign in on this tablet. */
    fun observeDirectory(): Flow<List<StaffMember>> = directory.observeStaff().map { rows -> rows.map { it.toMember() } }

    suspend fun unlock(staffId: String, pin: String): UnlockResult {
        val now = clock.millis()
        if (now < lockedUntilEpochMs) {
            val seconds = (lockedUntilEpochMs - now + 999) / 1000
            return UnlockResult.Refused("Trop d'essais. Réessayez dans $seconds s.")
        }
        val person = directory.staff(staffId)?.toMember() ?: return UnlockResult.Refused("Personne inconnue sur cette tablette.")
        if (!person.active) return UnlockResult.Refused("Ce compte est désactivé.")
        val hash = person.pinHash ?: return UnlockResult.Refused("Cette personne ne peut pas se connecter sur cette tablette.")
        // PBKDF2 takes a noticeable moment on older tablets; keep it off the main thread.
        val matches = withContext(Dispatchers.Default) { PinHashes.verify(pin, hash) }
        if (!matches) {
            failedAttempts++
            if (failedAttempts >= MAX_ATTEMPTS) {
                failedAttempts = 0
                lockedUntilEpochMs = now + LOCKOUT_MS
                return UnlockResult.Refused("Code PIN incorrect. Trop d'essais : attendez 30 secondes.")
            }
            return UnlockResult.Refused("Code PIN incorrect.")
        }
        failedAttempts = 0
        _current.value = person
        return UnlockResult.Unlocked(person)
    }

    fun lock() {
        _current.value = null
    }

    private companion object {
        const val MAX_ATTEMPTS = 5
        const val LOCKOUT_MS = 30_000L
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
