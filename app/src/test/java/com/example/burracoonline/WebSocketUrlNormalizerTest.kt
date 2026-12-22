package com.example.burracoonline

import com.example.burracoonline.network.normalizeWebSocketUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class WebSocketUrlNormalizerTest {

    @Test
    fun `converts render https url to wss with ws path`() {
        assertEquals(
            "wss://burraco.onrender.com/ws",
            normalizeWebSocketUrl("https://burraco.onrender.com")
        )
    }

    @Test
    fun `prepends wss and appends ws for bare domain with trailing slash`() {
        assertEquals(
            "wss://burraco.onrender.com/ws",
            normalizeWebSocketUrl("burraco.onrender.com/")
        )
    }

    @Test
    fun `preserves local emulator ws url`() {
        assertEquals(
            "ws://10.0.2.2:8080/ws",
            normalizeWebSocketUrl("ws://10.0.2.2:8080/ws")
        )
    }

    @Test
    fun `converts local http url to ws with ws path`() {
        assertEquals(
            "ws://192.168.1.10:8080/ws",
            normalizeWebSocketUrl("http://192.168.1.10:8080")
        )
    }

    @Test
    fun `preserves wss url already containing ws path`() {
        assertEquals(
            "wss://my-app.onrender.com/ws",
            normalizeWebSocketUrl("wss://my-app.onrender.com/ws")
        )
    }

    @Test
    fun `returns empty string for blank input`() {
        assertEquals("", normalizeWebSocketUrl("   "))
    }
}
