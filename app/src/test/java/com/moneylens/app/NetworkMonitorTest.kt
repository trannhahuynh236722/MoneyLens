package com.moneylens.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

class NetworkMonitorTest {

    @Test
    fun resolveDataMode_returnsRemote_onlyWhenAuthenticatedAndOnline() {
        assertEquals(DataMode.REMOTE, NetworkMonitor.resolveDataMode(isLoggedIn = true, isOnline = true))
    }

    @Test
    fun resolveDataMode_returnsLocal_whenUnauthenticatedOrOffline() {
        assertEquals(DataMode.LOCAL, NetworkMonitor.resolveDataMode(isLoggedIn = false, isOnline = true))
        assertEquals(DataMode.LOCAL, NetworkMonitor.resolveDataMode(isLoggedIn = true, isOnline = false))
        assertEquals(DataMode.LOCAL, NetworkMonitor.resolveDataMode(isLoggedIn = false, isOnline = false))
    }
}
