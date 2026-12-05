import com.mtolba.printerhubpro.faults.web.DocUrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the fetcher is allowed to ask for. Every case here is a refusal the fetcher must make before a
 * socket is opened, so this test needs no network and cannot be satisfied by a lucky connection.
 */
class DocUrlPolicyTest {

    private fun refused(url: String): Boolean = DocUrlPolicy.check(url) is DocUrlPolicy.Verdict.Refused
    private fun allowed(url: String): Boolean = DocUrlPolicy.check(url) is DocUrlPolicy.Verdict.Allowed

    @Test
    fun `only https is allowed`() {
        assertTrue(refused("http://support.brother.com/faq"))
        assertTrue(refused("file:///etc/passwd"))
        assertTrue(refused("ftp://example.com/x"))
        assertTrue(refused("javascript:alert(1)"))
        assertTrue(refused("support.brother.com/faq"))
        assertTrue(refused(""))
        assertTrue(allowed("https://support.brother.com/faq"))
    }

    @Test
    fun `credentials in the url are refused`() {
        assertTrue(refused("https://user:pass@support.brother.com/faq"))
        assertTrue(refused("https://user@support.brother.com/faq"))
    }

    @Test
    fun `loopback and private literals are refused`() {
        assertTrue(refused("https://127.0.0.1/"))
        assertTrue(refused("https://127.1.2.3/"))
        assertTrue(refused("https://localhost/"))
        assertTrue(refused("https://10.0.0.1/"))
        assertTrue(refused("https://172.16.5.4/"))
        assertTrue(refused("https://192.168.1.10/"))
        assertTrue(refused("https://169.254.1.1/"))
        assertTrue(refused("https://0.0.0.0/"))
        assertTrue(refused("https://[::1]/"))
        assertTrue(refused("https://[fe80::1]/"))
        assertTrue(refused("https://[fd00::1]/"))
        assertTrue(refused("https://224.0.0.1/"))
    }

    @Test
    fun `a non standard port is refused`() {
        assertTrue(refused("https://support.brother.com:8443/faq"))
        assertTrue(allowed("https://support.brother.com:443/faq"))
    }

    @Test
    fun `public vendor hosts are allowed`() {
        assertTrue(allowed("https://support.brother.com/faq"))
        assertTrue(allowed("https://ij.start.canon/en/"))
        assertTrue(allowed("https://support.hp.com/us-en/document/c0001"))
        assertTrue(allowed("https://www.lexmark.com/en_us/support.html"))
    }
}
