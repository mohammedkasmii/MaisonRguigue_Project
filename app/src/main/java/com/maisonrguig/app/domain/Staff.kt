package com.maisonrguig.app.domain

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class StaffRole(val wireName: String, val label: String) {
    ADMIN("admin", "Admin"),
    MANAGER("manager", "Manager"),
    CAISSIER("caissier", "Caissier"),
    PRODUCTION("production", "Production"),
    ;

    companion object {
        fun fromWire(value: String): StaffRole? = entries.firstOrNull { it.wireName == value }
    }
}

enum class TabletKind(val wireName: String) {
    COUNTER("counter"),
    PRODUCTION("production"),
    ;

    companion object {
        fun fromWire(value: String?): TabletKind? = entries.firstOrNull { it.wireName == value }
    }
}

/**
 * Same matrix as app.staff_has_permission on the server. The server decides; the tablet uses this
 * only to show the right screens. Entries "to confirm" in PROJECT_PLAN.md §4 stay denied.
 */
enum class Permission(private val allowed: Set<StaffRole>) {
    CREATE_ORDER(setOf(StaffRole.ADMIN, StaffRole.MANAGER, StaffRole.CAISSIER)),
    CREATE_PASSAGE(setOf(StaffRole.ADMIN, StaffRole.MANAGER)),
    MANAGE_CATALOGUE(setOf(StaffRole.ADMIN, StaffRole.MANAGER)),
    COMPLETE_WORK(setOf(StaffRole.ADMIN, StaffRole.MANAGER)),
    COLLECT_ORDER(setOf(StaffRole.ADMIN, StaffRole.MANAGER)),
    VIEW_AUDIT(setOf(StaffRole.ADMIN, StaffRole.MANAGER)),
    ;

    fun grantedTo(roles: Set<StaffRole>): Boolean = roles.any { it in allowed }
}

data class StaffMember(
    val id: String,
    val displayName: String,
    val active: Boolean,
    val roles: Set<StaffRole>,
    val teamCodes: Set<String>,
    /** Present only for people who may sign in on this tablet (server rule app.may_unlock_tablet). */
    val pinHash: String?,
) {
    fun may(permission: Permission): Boolean = active && permission.grantedTo(roles)

    val canSignIn: Boolean get() = active && pinHash != null

    val rolesLabel: String get() = StaffRole.entries.filter { it in roles }.joinToString(", ") { it.label }
}

/**
 * Checks a PIN against the server's PBKDF2-HMAC-SHA256 hash, offline. Format:
 * `pbkdf2-sha256$<iterations>$<base64 salt>$<base64 hash>` (supabase/migrations/..._identity.sql).
 */
object PinHashes {
    private const val PREFIX = "pbkdf2-sha256"
    /** Pilot rule, shared with supabase/scripts/dev_tablets.py hash-pin: 6 to 12 digits. */
    const val MIN_LENGTH = 6
    const val MAX_LENGTH = 12
    private val PIN_PATTERN = Regex("^[0-9]{$MIN_LENGTH,$MAX_LENGTH}$")

    fun isWellFormedPin(pin: String): Boolean = PIN_PATTERN.matches(pin)

    fun verify(pin: String, encoded: String): Boolean {
        if (!isWellFormedPin(pin)) return false
        val parts = encoded.split('$')
        if (parts.size != 4 || parts[0] != PREFIX) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it in 10_000..10_000_000 } ?: return false
        val decoder = Base64.getDecoder()
        val salt = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { decoder.decode(parts[3]) }.getOrNull() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        val actual = derive(pin, salt, iterations, expected.size * 8)
        // Constant-time comparison.
        return MessageDigest.isEqual(actual, expected)
    }

    /** Produces a hash in the server's format; used by tests and the later admin screen. */
    fun encode(pin: String, salt: ByteArray, iterations: Int = 100_000): String {
        require(isWellFormedPin(pin)) { "PIN must be $MIN_LENGTH to $MAX_LENGTH digits" }
        val encoder = Base64.getEncoder()
        return listOf(PREFIX, iterations.toString(), encoder.encodeToString(salt), encoder.encodeToString(derive(pin, salt, iterations, 256)))
            .joinToString("$")
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int, bits: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, bits)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
