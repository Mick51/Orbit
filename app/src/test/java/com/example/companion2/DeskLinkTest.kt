package com.example.companion2

import org.junit.Assert.assertEquals
import org.junit.Test

class DeskLinkTest {
    @Test
    fun testParseHostPort() {
        assertEquals("192.168.1.50" to 47800, parseHostPort("192.168.1.50"))
        assertEquals("192.168.1.50" to 12345, parseHostPort("192.168.1.50:12345"))
        assertEquals("192.168.1.50" to 47800, parseHostPort("http://192.168.1.50:47800/hello"))
        assertEquals("192.168.1.50" to 47800, parseHostPort("https://192.168.1.50/path"))
        assertEquals("192.168.1.50" to 47800, parseHostPort("   http://192.168.1.50:47800/path/subpath  "))
    }
}
