package app.wattit.car.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Raw bytes of the encrypted token file. Null when there is no file. */
interface TokenFile {
    fun read(): ByteArray?
    fun write(bytes: ByteArray)
    fun delete()
}

/** Encrypts and decrypts the token with a key that never leaves the device (Android Keystore). */
interface TokenCipher {
    fun encrypt(plain: ByteArray): ByteArray

    /** Throws when the key is gone or the bytes are damaged. */
    fun decrypt(sealed: ByteArray): ByteArray
}

/**
 * The device token (`POST /api/car/devices`), kept encrypted on the device.
 *
 * Rules from the car app guide: issue once; when the stored token cannot be read (no file, key gone,
 * damaged file) delete the file and issue again; after a 401 from an API that needs the token, call
 * [invalidate] and ask once more. A new token counts as a new device (savings and departures start over),
 * so nothing else triggers a new one. Issuing can fail (offline, 429 per IP): then there is no token for
 * now and the next [get] tries again. The calculation APIs work without a token.
 */
class DeviceTokens(
    private val file: TokenFile,
    private val cipher: TokenCipher,
    private val register: suspend () -> HttpResult,
) {
    private val mutex = Mutex()
    private var cached: String? = null

    suspend fun get(): String? = mutex.withLock {
        cached?.let { return@withLock it }
        val stored = readStored()
        if (stored != null) {
            cached = stored
            return@withLock stored
        }
        issue()
    }

    /**
     * Calls an API that needs the token. On a 401 the stored token is dropped, a new one issued and the call
     * made once more (guide section 4); a second 401 is returned as is. Null when there is no token.
     */
    suspend fun authed(call: suspend (String) -> HttpResult): HttpResult? {
        val token = get() ?: return null
        val first = call(token)
        if (first !is HttpResult.Status || first.code != 401) return first
        invalidate(token)
        val again = get() ?: return null
        return call(again)
    }

    /** "절약 기록 새로 시작": drop the token so the next [get] registers as a new device. */
    suspend fun reset() = mutex.withLock {
        cached = null
        runCatching { file.delete() }
    }

    /** Forget a token the server refused (401) and issue a new one on the next [get]. */
    suspend fun invalidate(refused: String) = mutex.withLock {
        if (cached == refused || cached == null) {
            cached = null
            runCatching { file.delete() }
        }
    }

    private fun readStored(): String? {
        val sealed = runCatching { file.read() }.getOrNull() ?: return null
        val token = runCatching { String(cipher.decrypt(sealed), Charsets.UTF_8) }.getOrNull()
        if (token.isNullOrBlank()) {
            runCatching { file.delete() }
            return null
        }
        return token
    }

    private suspend fun issue(): String? {
        val result = register()
        if (result !is HttpResult.Ok) return null
        val token = runCatching { ApiJson.parseDevice(result.body).deviceToken }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return null
        cached = token
        // Keep using the token for this run even if it cannot be stored; the next run issues again.
        runCatching { file.write(cipher.encrypt(token.toByteArray(Charsets.UTF_8))) }
        return token
    }
}
