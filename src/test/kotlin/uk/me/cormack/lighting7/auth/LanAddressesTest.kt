package uk.me.cormack.lighting7.auth

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class LanAddressesTest {
    private fun ip(vararg octets: Int) = InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray())

    private val wired = ip(10, 0, 0, 5)
    private val wifi = ip(192, 168, 1, 20)
    private val other = ip(172, 16, 0, 9)

    @Test
    fun `the default route's address goes first`() {
        assertEquals(listOf(wifi, wired, other), preferRouted(listOf(wired, wifi, other), wifi))
    }

    @Test
    fun `an address already first stays first`() {
        assertEquals(listOf(wired, wifi), preferRouted(listOf(wired, wifi), wired))
    }

    @Test
    fun `no default route keeps enumeration order`() {
        assertEquals(listOf(wired, wifi), preferRouted(listOf(wired, wifi), null))
    }

    @Test
    fun `a routed address that is not a LAN address keeps enumeration order`() {
        assertEquals(listOf(wired, wifi), preferRouted(listOf(wired, wifi), ip(100, 64, 0, 1)))
        assertEquals(listOf(wired, wifi), preferRouted(listOf(wired, wifi), ip(0, 0, 0, 0)))
    }

    @Test
    fun `no LAN addresses stays empty`() {
        assertEquals(emptyList(), preferRouted(emptyList(), wifi))
    }
}
