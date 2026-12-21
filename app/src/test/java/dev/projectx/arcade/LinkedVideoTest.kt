package dev.projectx.arcade

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LinkedVideoTest {
    @Test fun invitationsStayOnTheLocalWifiSubnet() {
        fun allowed(ip: String, prefix: Int = 24) = LinkedVideo.sameSubnet(
            InetAddress.getByName("192.168.1.4"), InetAddress.getByName(ip), prefix)
        assertTrue(allowed("192.168.1.15"))
        assertFalse(allowed("192.168.1.4"))
        assertFalse(allowed("192.168.2.15"))
        assertFalse(allowed("192.168.1.200", 25))
        assertFalse(allowed("192.168.1.15", 0))
        assertFalse(allowed("127.0.0.1"))
        assertFalse(allowed("::1"))
        assertFalse(allowed("203.0.113.1", 1))
    }
}
