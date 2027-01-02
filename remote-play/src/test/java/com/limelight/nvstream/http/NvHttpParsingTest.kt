package com.limelight.nvstream.http

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvHttpParsingTest {
    @Test
    fun parsesRealSunshineServerInfoXml() {
        val xml =
            """<?xml version="1.0" encoding="utf-8"?>
            <root status_code="200">
              <hostname>fedora</hostname>
              <appversion>7.1.431.-1</appversion>
              <GfeVersion>3.23.0.74</GfeVersion>
              <uniqueid>C20A7A85-A407-3900-500B-35FFF793DEF7</uniqueid>
              <HttpsPort>47984</HttpsPort>
              <ExternalPort>47989</ExternalPort>
              <mac>00:00:00:00:00:00</mac>
              <LocalIP>192.168.15.66</LocalIP>
              <ServerCodecModeSupport>1835777</ServerCodecModeSupport>
              <PairStatus>0</PairStatus>
              <currentgame>0</currentgame>
              <state>SUNSHINE</state>
            </root>
            """.trimIndent()

        assertEquals("fedora", NvHTTP.getXmlString(xml, "hostname", false))
        assertEquals("7.1.431.-1", NvHTTP.getXmlString(xml, "appversion", true))
        assertEquals("47984", NvHTTP.getXmlString(xml, "HttpsPort", false))
        assertEquals("0", NvHTTP.getXmlString(xml, "PairStatus", true))
        assertTrue(xml.contains("SUNSHINE"))
    }

    @Test
    fun parsesSunshineAppListXml() {
        val xml =
            """<?xml version="1.0" encoding="utf-8"?>
            <root status_code="200">
              <applist>
                <App>
                  <AppTitle>Desktop</AppTitle>
                  <ID>581581104</ID>
                  <IsHdrSupported>0</IsHdrSupported>
                </App>
                <App>
                  <AppTitle>Steam</AppTitle>
                  <ID>123456</ID>
                  <IsHdrSupported>1</IsHdrSupported>
                </App>
              </applist>
            </root>
            """.trimIndent()

        val apps = NvHTTP.getAppListByReader(StringReader(xml))
        assertEquals(2, apps.size)
        assertEquals("Desktop", apps[0].appName)
        assertEquals(581581104, apps[0].appId)
        assertEquals(false, apps[0].isHdrSupported)
        assertEquals("Steam", apps[1].appName)
        assertEquals(123456, apps[1].appId)
        assertEquals(true, apps[1].isHdrSupported)
    }

    @Test
    fun rejectsHostSuppliedDnsNamesInServerInfoIpFields() {
        assertNull(NvHTTP.parseHostIpLiteral("evil.example.com"))
        assertNull(NvHTTP.parseHostIpLiteral("127.0.0.1"))
        assertEquals("192.168.15.66", NvHTTP.parseHostIpLiteral("192.168.15.66"))
    }
}
