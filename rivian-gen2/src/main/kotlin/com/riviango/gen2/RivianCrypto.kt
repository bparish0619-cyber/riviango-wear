package com.riviango.gen2

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives shared by Rivian Gen 1, Gen 2 (R1T/R1S), and R2.
 *
 * Improvements over RivianGo Wear v1.0.0 (`WatchKeyManager`):
 * - Caches the `secp256r1` [ECParameterSpec] once instead of generating a throwaway
 *   EC KeyPair on every single command HMAC call.
 * - Supports decoding private keys in both PEM-Base64 (`rivian-python-client` format),
 *   raw PEM, and raw PKCS#8 Base64 (RivianGo Wear v1.0.0 format) for seamless upgrades.
 * - Uses constant-time digest comparison via [MessageDigest.isEqual].
 */
object RivianCrypto {

    private const val CURVE_NAME = "secp256r1"
    private const val HMAC_SHA256 = "HmacSHA256"
    private const val UNCOMPRESSED_POINT_PREFIX: Byte = 0x04
    private const val COORDINATE_BYTES = 32
    private const val UNCOMPRESSED_KEY_BYTES = 1 + COORDINATE_BYTES * 2 // 65 bytes

    /** Cached NIST P-256 curve parameters. */
    val SECP256R1_SPEC: ECParameterSpec by lazy {
        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec(CURVE_NAME))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    data class EcKeyPairMaterial(
        /** Uncompressed X9.62 point (`04 || x || y`) encoded as 130 lowercase hex characters. */
        val publicKeyX962Hex: String,
        /** Base64-encoded PKCS#8 PEM private key (compatible with `rivian-python-client`). */
        val privateKeyPemBase64: String,
        /** Raw PKCS#8 DER bytes encoded as Base64 (compatible with RivianGo Wear v1.0.0). */
        val privateKeyDerBase64: String,
    )

    fun generateKeyPair(): EcKeyPairMaterial {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(CURVE_NAME))
        val pair = kpg.generateKeyPair()
        val pub = pair.public as ECPublicKey
        val priv = pair.private as ECPrivateKey

        val pubHex = encodePublicKeyX962Hex(pub)
        val der = priv.encoded
        val derBase64 = Base64.getEncoder().encodeToString(der)
        val pem = buildString {
            append("-----BEGIN PRIVATE KEY-----\n")
            val b64 = Base64.getMimeEncoder(64, byteArrayOf('\n'.code.toByte())).encodeToString(der)
            append(b64)
            append("\n-----END PRIVATE KEY-----\n")
        }
        val pemBase64 = Base64.getEncoder().encodeToString(pem.toByteArray(Charsets.UTF_8))

        return EcKeyPairMaterial(
            publicKeyX962Hex = pubHex,
            privateKeyPemBase64 = pemBase64,
            privateKeyDerBase64 = derBase64,
        )
    }

    fun encodePublicKeyX962Hex(publicKey: ECPublicKey): String {
        val x = toFixed32Bytes(publicKey.w.affineX)
        val y = toFixed32Bytes(publicKey.w.affineY)
        val raw = ByteArray(UNCOMPRESSED_KEY_BYTES)
        raw[0] = UNCOMPRESSED_POINT_PREFIX
        System.arraycopy(x, 0, raw, 1, COORDINATE_BYTES)
        System.arraycopy(y, 0, raw, 1 + COORDINATE_BYTES, COORDINATE_BYTES)
        return raw.toHexLower()
    }

    fun decodePublicKeyX962Hex(hex: String): ECPublicKey {
        val cleaned = hex.trim()
        val bytes = cleaned.hexToBytes()
        require(bytes.size == UNCOMPRESSED_KEY_BYTES && bytes[0] == UNCOMPRESSED_POINT_PREFIX) {
            "Expected 65-byte uncompressed X9.62 P-256 public key (0x04 prefix), got ${bytes.size} bytes"
        }
        val x = BigInteger(1, bytes.copyOfRange(1, 1 + COORDINATE_BYTES))
        val y = BigInteger(1, bytes.copyOfRange(1 + COORDINATE_BYTES, UNCOMPRESSED_KEY_BYTES))
        val spec = ECPublicKeySpec(ECPoint(x, y), SECP256R1_SPEC)
        return KeyFactory.getInstance("EC").generatePublic(spec) as ECPublicKey
    }

    /**
     * Decodes a P-256 PKCS#8 private key from any of:
     * 1. Raw PEM (`-----BEGIN PRIVATE KEY-----...`)
     * 2. Base64-encoded PEM (`rivian-python-client` format)
     * 3. Base64-encoded DER PKCS#8 (`WatchKeyManager` v1.0.0 format)
     */
    fun decodePrivateKey(encoded: String): ECPrivateKey {
        val trimmed = encoded.trim()
        val derBytes: ByteArray = when {
            trimmed.startsWith("-----BEGIN") -> stripPemHeaders(trimmed)
            else -> {
                val decoded = Base64.getMimeDecoder().decode(trimmed)
                val asUtf8 = decoded.toString(Charsets.UTF_8)
                if (asUtf8.contains("-----BEGIN")) {
                    stripPemHeaders(asUtf8)
                } else {
                    decoded
                }
            }
        }
        return KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(derBytes)) as ECPrivateKey
    }

    /**
     * Derives the 32-byte shared secret used across Gen 1, Gen 2, and R2:
     * `HKDF-SHA256(ikm = ECDH(phonePrivateKey, vehiclePublicKey), salt = 32 zero bytes, info = "", len = 32)`
     */
    fun deriveSharedSecret(privateKey: ECPrivateKey, vehiclePublicKeyHex: String): ByteArray {
        val vehiclePublicKey = decodePublicKeyX962Hex(vehiclePublicKeyHex)
        return deriveSharedSecret(privateKey, vehiclePublicKey)
    }

    fun deriveSharedSecret(privateKeyEncoded: String, vehiclePublicKeyHex: String): ByteArray =
        deriveSharedSecret(decodePrivateKey(privateKeyEncoded), vehiclePublicKeyHex)

    fun deriveSharedSecret(privateKey: ECPrivateKey, vehiclePublicKey: ECPublicKey): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey)
        ka.doPhase(vehiclePublicKey, true)
        val ecdhSecret = ka.generateSecret()
        return hkdfSha256(ikm = ecdhSecret, salt = ByteArray(32), info = ByteArray(0), length = 32)
    }

    /**
     * RFC 5869 HKDF-SHA256 Extract + Expand.
     */
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray = ByteArray(32),
        info: ByteArray = ByteArray(0),
        length: Int = 32,
    ): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)

        val output = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val mac = Mac.getInstance(HMAC_SHA256)
            mac.init(SecretKeySpec(prk, HMAC_SHA256))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, output, offset, copyLen)
            offset += copyLen
            counter++
        }
        return output
    }

    fun hmacSha256(secret: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(secret, HMAC_SHA256))
        return mac.doFinal(data)
    }

    fun hmacSha256Hex(secret: ByteArray, data: ByteArray): String =
        hmacSha256(secret, data).toHexLower()

    /**
     * Signs a legacy `sendVehicleCommand` payload: lowercase hex HMAC-SHA256 over `command + timestampMs`.
     */
    fun signLegacyCommand(command: String, timestampMs: Long, secret: ByteArray): String =
        hmacSha256Hex(secret, (command + timestampMs.toString()).toByteArray(Charsets.UTF_8))

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    private fun stripPemHeaders(pem: String): ByteArray {
        val body = pem.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("-----") }
            .joinToString("")
        return Base64.getDecoder().decode(body)
    }

    private fun toFixed32Bytes(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == COORDINATE_BYTES -> raw
            raw.size == COORDINATE_BYTES + 1 && raw[0] == 0.toByte() ->
                raw.copyOfRange(1, raw.size)
            raw.size < COORDINATE_BYTES -> {
                val padded = ByteArray(COORDINATE_BYTES)
                System.arraycopy(raw, 0, padded, COORDINATE_BYTES - raw.size, raw.size)
                padded
            }
            else -> throw IllegalArgumentException("EC coordinate exceeds 32 bytes: ${raw.size}")
        }
    }
}

fun ByteArray.toHexLower(): String {
    val hexChars = "0123456789abcdef"
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = hexChars[v ushr 4]
        out[i * 2 + 1] = hexChars[v and 0x0F]
    }
    return String(out)
}

fun String.hexToBytes(): ByteArray {
    val clean = trim()
    require(clean.length % 2 == 0) { "Hex string must have even length, got ${clean.length}" }
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = Character.digit(clean[i * 2], 16)
        val lo = Character.digit(clean[i * 2 + 1], 16)
        require(hi >= 0 && lo >= 0) { "Invalid hex character at index ${i * 2}" }
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}
