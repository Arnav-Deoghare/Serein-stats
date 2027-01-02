package com.serein.sync

import com.google.crypto.tink.subtle.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The building blocks, taken from Nook: HMAC-SHA256, HKDF (RFC 5869), AES-256-GCM and X25519. Nothing is made up here. */
internal object Primitives {
    private val random = SecureRandom()

    fun randomBytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    fun randomInt(below: Int) = random.nextInt(below)
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32)
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        var out = ByteArray(0)
        var previous = ByteArray(0)
        var counter = 1
        while (out.size < length) {
            previous = hmac(prk, previous + info + byteArrayOf(counter++.toByte()))
            out += previous
        }
        return out.copyOf(length)
    }

    private const val NONCE = 12

    /** A random nonce, then what AES-256-GCM makes of [data]. [about] isn't in it, but opening needs the same. */
    fun seal(key: ByteArray, data: ByteArray, about: ByteArray): ByteArray {
        val nonce = randomBytes(NONCE)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, about).doFinal(data)
    }

    /** Null when the key is another one, or when anything was changed. */
    fun open(key: ByteArray, sealed: ByteArray, about: ByteArray): ByteArray? = try {
        cipher(Cipher.DECRYPT_MODE, key, sealed.copyOf(NONCE), about).doFinal(sealed, NONCE, sealed.size - NONCE)
    } catch (e: Exception) {
        null
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, about: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        updateAAD(about)
    }
}

/** The key that all paired devices have, and nobody else. Every file is sealed with it, together with the file's name. */
internal class SyncKey(val bytes: ByteArray) {
    init { require(bytes.size == 32) }
    private val seal = Primitives.hkdf(bytes, ByteArray(0), "serein/v1/seal".toByteArray(), 32)
    private val names = Primitives.hkdf(bytes, ByteArray(0), "serein/v1/names".toByteArray(), 32)

    /** Tells one key from another without giving it away. */
    val label = tag("key")

    /** Stands for [text] in a file name, which Google can read. */
    fun tag(text: String) = Primitives.hex(Primitives.hmac(names, text.toByteArray())).take(20)

    fun seal(name: String, data: ByteArray) = Primitives.seal(seal, data, name.toByteArray())
    fun open(name: String, sealed: ByteArray) = Primitives.open(seal, sealed, name.toByteArray())

    companion object { fun create() = SyncKey(Primitives.randomBytes(32)) }
}

/**
 * Nook's invite, which hands the [SyncKey] to a new device. Both devices turn a 12-character code into the
 * same key and the same file names. Each puts a one-time public key there, sealed with the code, so only
 * someone who knows the code can take part. The code is never sent anywhere, and the SyncKey is sealed
 * with both the code and the two one-time keys. So finding the code out later doesn't help anyone.
 */
internal object Invite {
    /** No I, L, O or U, so the code can't be misread. */
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val LENGTH = 12
    const val PREFIX = "i-"

    fun newCode() = String(CharArray(LENGTH) { ALPHABET[Primitives.randomInt(ALPHABET.length)] })

    /** K7QF29XMTRB4 as K7QF-29XM-TRB4. */
    fun pretty(code: String) = code.chunked(4).joinToString("-")

    /** The code in what a person typed, or null if it isn't one. */
    fun normalize(input: String): String? = input.uppercase().filter { it !in " -_." }
        .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }
        .takeIf { it.size == LENGTH && it.all { ch -> ch in ALPHABET } }?.joinToString("")

    class Code(code: String) {
        private val salt = "serein/v1/invite".toByteArray()
        val key = Primitives.hkdf(code.toByteArray(), salt, "key".toByteArray(), 32)
        private val topic = Primitives.hex(Primitives.hkdf(code.toByteArray(), salt, "topic".toByteArray(), 16))
        val fromJoiner = "$PREFIX$topic-j"
        val fromHost = "$PREFIX$topic-h"
    }

    class OneTimeKey {
        val private: ByteArray = X25519.generatePrivateKey()
        val public: ByteArray = X25519.publicFromPrivate(private)
    }

    /** What the new device puts down. The name is sealed in, so one side's file can't pass for the other's. */
    fun ask(code: Code, me: OneTimeKey) = Primitives.seal(code.key, me.public, code.fromJoiner.toByteArray())

    /** What the first device answers to [asked], or null if that wasn't made with this code. */
    fun answer(code: Code, asked: ByteArray, key: SyncKey): ByteArray? {
        val joiner = Primitives.open(code.key, asked, code.fromJoiner.toByteArray())?.takeIf { it.size == 32 } ?: return null
        val me = OneTimeKey()
        val wrapped = Primitives.seal(wrapping(code, me.private, joiner, me.public, joiner) ?: return null, key.bytes, WRAP)
        return Primitives.seal(code.key, me.public + wrapped, code.fromHost.toByteArray())
    }

    fun accept(code: Code, me: OneTimeKey, answer: ByteArray): SyncKey? {
        val opened = Primitives.open(code.key, answer, code.fromHost.toByteArray())?.takeIf { it.size > 32 } ?: return null
        val host = opened.copyOf(32)
        val key = Primitives.open(wrapping(code, me.private, host, host, me.public) ?: return null, opened.copyOfRange(32, opened.size), WRAP)
        return key?.takeIf { it.size == 32 }?.let(::SyncKey)
    }

    private val WRAP = "serein/v1/wrap".toByteArray()

    private fun wrapping(code: Code, private: ByteArray, theirs: ByteArray, host: ByteArray, joiner: ByteArray): ByteArray? = try {
        Primitives.hkdf(X25519.computeSharedSecret(private, theirs) + code.key, host + joiner, WRAP, 32)
    } catch (e: java.security.InvalidKeyException) {
        null
    }
}
