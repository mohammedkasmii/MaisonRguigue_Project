package com.maisonrguig.app.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StaffTest {
    /** Hash of development PIN 333333 for the fictional caissier in supabase/seed.sql (dev_tablets.py hash_pin). */
    private val seedCaissierHash = "pbkdf2-sha256\$100000\$Y2rgSIfIePv+EYueZwVZjQ==\$qovuihhAI4FnaYLSJE4Be06o30QtSVtlgmTqV3vUj6g="

    /** Hash of the old 4-digit development PIN 3000, made before the 6-digit rule. */
    private val shortPinHash = "pbkdf2-sha256\$100000\$Y2rgSIfIePv+EYueZwVZjQ==\$fCm6mt9uh6nT/v/u7MM3cXjFC31qM8zk70KTCFIL2II="

    @Test
    fun verifiesAPinHashProducedByTheServerTooling() {
        assertTrue(PinHashes.verify("333333", seedCaissierHash))
    }

    @Test
    fun pinsShorterThanSixDigitsAreRefusedEvenWithAMatchingHash() {
        assertFalse(PinHashes.verify("3000", shortPinHash))
        assertFalse(PinHashes.isWellFormedPin("12345"))
        assertTrue(PinHashes.isWellFormedPin("123456"))
        assertFalse(PinHashes.isWellFormedPin("1234567890123"))
        assertThrows(IllegalArgumentException::class.java) { PinHashes.encode("12345", ByteArray(16)) }
    }

    @Test
    fun refusesWrongOrMalformedPins() {
        assertFalse(PinHashes.verify("333334", seedCaissierHash))
        assertFalse(PinHashes.verify("", seedCaissierHash))
        assertFalse(PinHashes.verify("333a33", seedCaissierHash))
        assertFalse(PinHashes.verify("333333", "plain-text"))
        assertFalse(PinHashes.verify("333333", "pbkdf2-sha256\$1\$AA==\$AA=="))
    }

    @Test
    fun encodeAndVerifyRoundTrip() {
        val hash = PinHashes.encode("482916", ByteArray(16) { it.toByte() }, iterations = 20_000)
        assertTrue(PinHashes.verify("482916", hash))
        assertFalse(PinHashes.verify("482917", hash))
    }

    @Test
    fun permissionsMatchTheServerMatrix() {
        fun member(vararg roles: StaffRole, active: Boolean = true) =
            StaffMember("id", "Fictif", active, roles.toSet(), emptySet(), pinHash = null)

        assertTrue(member(StaffRole.CAISSIER).may(Permission.CREATE_ORDER))
        assertFalse(member(StaffRole.CAISSIER).may(Permission.CREATE_PASSAGE))
        assertTrue(member(StaffRole.MANAGER).may(Permission.CREATE_PASSAGE))
        assertTrue(member(StaffRole.ADMIN).may(Permission.CREATE_ORDER))
        assertFalse(member(StaffRole.PRODUCTION).may(Permission.CREATE_ORDER))
        assertFalse(member(StaffRole.PRODUCTION).may(Permission.CREATE_PASSAGE))
        assertFalse(member(StaffRole.MANAGER, active = false).may(Permission.CREATE_ORDER))
    }
}
