package com.maisonrguig.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalReferencesTest {
    @Test
    fun formatsOrderAndPassageReferences() {
        assertEquals("A-0001", LocalReferences.format("A", ReferenceKind.ORDER, 1))
        assertEquals("A-0147", LocalReferences.format("A", ReferenceKind.ORDER, 147))
        assertEquals("B2-12345", LocalReferences.format("B2", ReferenceKind.ORDER, 12345))
        assertEquals("A-P0001", LocalReferences.format("A", ReferenceKind.PASSAGE, 1))
    }

    @Test
    fun orderAndPassageReferencesNeverCollide() {
        assertNotEquals(
            LocalReferences.format("A", ReferenceKind.ORDER, 1),
            LocalReferences.format("A", ReferenceKind.PASSAGE, 1),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSequenceZero() {
        LocalReferences.format("A", ReferenceKind.ORDER, 0)
    }

    @Test
    fun normalizesValidTabletCodesAndRejectsOthers() {
        assertEquals("B2", TabletCodes.normalize(" b2 "))
        assertEquals("CPT", TabletCodes.normalize("CPT"))
        assertNull(TabletCodes.normalize(""))
        assertNull(TabletCodes.normalize("1A"))
        assertNull(TabletCodes.normalize("ABCD"))
        assertNull(TabletCodes.normalize("A-1"))
    }

    @Test
    fun readsBackTheSequenceOnlyForThisTabletAndKind() {
        assertEquals(147L, LocalReferences.sequenceOf("A-0147", "A", ReferenceKind.ORDER))
        assertEquals(12L, LocalReferences.sequenceOf("A-P0012", "A", ReferenceKind.PASSAGE))
        assertEquals(null, LocalReferences.sequenceOf("A-P0012", "A", ReferenceKind.ORDER))
        assertEquals(null, LocalReferences.sequenceOf("B2-0003", "B", ReferenceKind.ORDER))
        assertEquals(null, LocalReferences.sequenceOf("AB-0003", "A", ReferenceKind.ORDER))
    }
}
