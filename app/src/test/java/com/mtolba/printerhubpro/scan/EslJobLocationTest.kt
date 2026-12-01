package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EslJobLocationTest {
    private val base = "http://10.0.0.9:80"

    private fun accept(location: String, port: Int = 80) = EslJobLocation.accept(base, location, "10.0.0.9", port)

    @Test fun `absolute path and relative paths resolve onto the scanner`() {
        assertEquals("http://10.0.0.9:80/eSCL/ScanJobs/1", accept("/eSCL/ScanJobs/1"))
        assertEquals("http://10.0.0.9:80/ScanJobs/2", accept("ScanJobs/2"))
    }

    @Test fun `same host explicit port is accepted`() {
        assertEquals("http://10.0.0.9/eSCL/ScanJobs/3", accept("http://10.0.0.9/eSCL/ScanJobs/3"))
    }

    @Test fun `another host is refused`() {
        assertNull(accept("http://192.168.1.50/eSCL/ScanJobs/1"))
    }

    @Test fun `same host on another port is refused`() {
        assertNull(accept("http://10.0.0.9:8080/eSCL/ScanJobs/1"))
    }

    @Test fun `other schemes, credentials and blanks are refused`() {
        assertNull(accept("https://10.0.0.9/eSCL/ScanJobs/1"))
        assertNull(accept("ftp://10.0.0.9/x"))
        assertNull(accept("http://user:pw@10.0.0.9/eSCL/ScanJobs/1"))
        assertNull(accept("   "))
    }
}
