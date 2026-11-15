package app.wattit.car.data

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceTokensTest {

    private class MemoryFile(var bytes: ByteArray? = null) : TokenFile {
        var writes = 0
        override fun read() = bytes
        override fun write(bytes: ByteArray) {
            writes++
            this.bytes = bytes
        }
        override fun delete() {
            bytes = null
        }
    }

    /** Reversible stand-in for the Keystore cipher; [broken] makes every decrypt fail like a lost key. */
    private class FakeCipher(var broken: Boolean = false) : TokenCipher {
        override fun encrypt(plain: ByteArray) = byteArrayOf(7) + plain.reversedArray()
        override fun decrypt(sealed: ByteArray): ByteArray {
            check(!broken && sealed.firstOrNull() == 7.toByte()) { "bad" }
            return sealed.copyOfRange(1, sealed.size).reversedArray()
        }
    }

    private fun issued(token: String) = HttpResult.Ok("""{"device_id": "d1", "device_token": "$token"}""")

    @Test
    fun issuesOnceAndStoresOnlyCiphertext() = runTest {
        val file = MemoryFile()
        var calls = 0
        val tokens = DeviceTokens(file, FakeCipher()) { calls++; issued("tok-1") }
        val all = (1..5).map { async { tokens.get() } }.awaitAll()
        assertEquals(List(5) { "tok-1" }, all)
        assertEquals(1, calls)
        assertEquals(1, file.writes)
        assertEquals(false, String(file.bytes!!, Charsets.UTF_8).contains("tok-1"))
    }

    @Test
    fun readsTheStoredTokenWithoutIssuing() = runTest {
        val cipher = FakeCipher()
        val file = MemoryFile(cipher.encrypt("saved".toByteArray()))
        var calls = 0
        val tokens = DeviceTokens(file, cipher) { calls++; issued("new") }
        assertEquals("saved", tokens.get())
        assertEquals(0, calls)
    }

    @Test
    fun undecryptableFileIsDeletedAndATokenIsIssued() = runTest {
        val file = MemoryFile(byteArrayOf(1, 2, 3))
        val tokens = DeviceTokens(file, FakeCipher()) { issued("fresh") }
        assertEquals("fresh", tokens.get())
        assertEquals("fresh", String(FakeCipher().decrypt(file.bytes!!)))
    }

    @Test
    fun lostKeyIsTreatedAsNoToken() = runTest {
        val good = FakeCipher()
        val file = MemoryFile(good.encrypt("old".toByteArray()))
        var calls = 0
        val tokens = DeviceTokens(file, FakeCipher(broken = true)) { calls++; issued("fresh") }
        assertEquals("fresh", tokens.get())
        assertEquals(1, calls)
        // Within the run the issued token is reused even though the stored copy cannot be read.
        assertEquals("fresh", tokens.get())
        assertEquals(1, calls)
    }

    @Test
    fun failedIssueGivesNoTokenAndTriesAgainLater() = runTest {
        val answers = ArrayDeque(listOf(HttpResult.Status(429, "", 60), HttpResult.Failed(java.io.IOException()), issued("late")))
        val tokens = DeviceTokens(MemoryFile(), FakeCipher()) { answers.removeFirst() }
        assertNull(tokens.get())
        assertNull(tokens.get())
        assertEquals("late", tokens.get())
    }

    @Test
    fun malformedAnswerGivesNoToken() = runTest {
        val tokens = DeviceTokens(MemoryFile(), FakeCipher()) { HttpResult.Ok("""{"device_id": "d1"}""") }
        assertNull(tokens.get())
    }

    @Test
    fun invalidateAfter401IssuesAgain() = runTest {
        val file = MemoryFile()
        val answers = ArrayDeque(listOf(issued("first"), issued("second")))
        val tokens = DeviceTokens(file, FakeCipher()) { answers.removeFirst() }
        assertEquals("first", tokens.get())
        tokens.invalidate("first")
        assertNull(file.bytes)
        assertEquals("second", tokens.get())
        // A late 401 for the old token does not throw away the new one.
        tokens.invalidate("first")
        assertEquals("second", tokens.get())
    }
}
