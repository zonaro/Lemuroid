package br.com.redclaw.jolven.remoteplay

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SunshineProtocolInstrumentedTest {
    @Test
    fun pairsWithSunshineAndListsApps() {
        val args = InstrumentationRegistry.getArguments()
        val hostAddress = args.getString("sunshine_host") ?: "192.168.15.66"
        val pin = args.getString("sunshine_pin") ?: ""
        assertTrue("sunshine_pin argument is required", pin.isNotBlank())

        val client = SunshineClient(ApplicationProvider.getApplicationContext())
        val info = client.fetchServerInfo(hostAddress)
        assertTrue(info.name.isNotBlank())
        assertTrue(info.appVersion.isNotBlank())
        assertTrue(info.httpsPort > 0)

        val (pairedHost, result) = client.pair(hostAddress, pin)
        assertEquals("Pairing with local Sunshine must succeed", SunshinePairResult.PAIRED, result)
        assertTrue(pairedHost.paired)
        assertTrue(client.loadHosts().any { it.address.equals(hostAddress, ignoreCase = true) && it.paired })

        val apps = client.listApps(pairedHost)
        assertFalse("Sunshine applist must not be empty", apps.isEmpty())
        assertTrue(apps.any { it.name.contains("Desktop", ignoreCase = true) })

        client.unpair(pairedHost)
        assertFalse(client.getPairState(pairedHost) == com.limelight.nvstream.http.PairingManager.PairState.PAIRED)
    }
}
