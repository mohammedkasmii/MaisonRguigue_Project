package com.maisonrguig.app.ui

import com.maisonrguig.app.data.local.DeviceSettingsEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class TabletStateTest {
    private val localOnly = DeviceSettingsEntity(tabletCode = "A", provisionedAtEpochMs = 1L)
    private val enrolled = localOnly.copy(serverTabletId = "tablet-id-A", tabletKind = "counter", enrolledAtEpochMs = 2L)

    @Test
    fun upgradedTabletWithOnlyALocalCodeMustSignInWithThatCode() {
        assertEquals(TabletState.NeedsEnrollment(existingCode = "A"), tabletStateOf(localOnly, backendConfigured = true))
    }

    @Test
    fun newTabletSignsIn() {
        assertEquals(TabletState.NeedsEnrollment(existingCode = null), tabletStateOf(null, backendConfigured = true))
    }

    @Test
    fun enrolledTabletIsReady() {
        assertEquals(TabletState.Ready("A"), tabletStateOf(enrolled, backendConfigured = true))
    }

    @Test
    fun withoutABackendTheLocalCodeIsEnough() {
        assertEquals(TabletState.Ready("A"), tabletStateOf(localOnly, backendConfigured = false))
        assertEquals(TabletState.NotProvisioned, tabletStateOf(null, backendConfigured = false))
    }
}
