package ru.restofleet.agent.data.mtls

import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * Минимальный DER PKCS#10 (RFC 2986) для EC P-256 без BouncyCastle в рантайме (реш. 616): субъект `CN=<имя>`,
 * открытый ключ — готовый `SubjectPublicKeyInfo` ([publicKeyDer] = `PublicKey.encoded`), атрибутов нет, подпись
 * `ecdsa-with-SHA256` делает [sign] (ключ AndroidKeyStore не покидает хранилище: подписывает он сам). Разбор и
 * проверку подписи делает тест на BouncyCastle (`testImplementation`).
 */
object CsrBuilder {
    private const val SEQUENCE = 0x30
    private const val SET = 0x31
    private const val INTEGER = 0x02
    private const val BIT_STRING = 0x03
    private const val OID = 0x06
    private const val UTF8_STRING = 0x0C
    private const val CONTEXT_0_CONSTRUCTED = 0xA0
    private const val SHORT_LENGTH_MAX = 0x7F
    private const val LONG_LENGTH = 0x80
    private const val BYTE_MASK = 0xFF
    private const val BITS_PER_BYTE = 8
    private const val PEM_LINE = 64

    /** 2.5.4.3 (commonName) */
    private val OID_COMMON_NAME = byteArrayOf(0x55, 0x04, 0x03)

    /** 1.2.840.10045.4.3.2 (ecdsa-with-SHA256) */
    private val OID_ECDSA_SHA256 =
        byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x04, 0x03, 0x02)

    fun build(commonName: String, publicKeyDer: ByteArray, sign: (ByteArray) -> ByteArray): String {
        val info = der(
            SEQUENCE,
            der(INTEGER, byteArrayOf(0)) + name(commonName) + publicKeyDer + der(CONTEXT_0_CONSTRUCTED, ByteArray(0)),
        )
        val algorithm = der(SEQUENCE, der(OID, OID_ECDSA_SHA256))
        val signature = der(BIT_STRING, byteArrayOf(0) + sign(info))
        return pem(der(SEQUENCE, info + algorithm + signature))
    }

    private fun name(commonName: String): ByteArray = der(
        SEQUENCE,
        der(SET, der(SEQUENCE, der(OID, OID_COMMON_NAME) + der(UTF8_STRING, commonName.encodeToByteArray()))),
    )

    internal fun der(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        out.write(length(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun length(size: Int): ByteArray {
        if (size <= SHORT_LENGTH_MAX) return byteArrayOf(size.toByte())
        val bytes = generateSequence(size) { it ushr BITS_PER_BYTE }.takeWhile { it > 0 }
            .map { (it and BYTE_MASK).toByte() }.toList().reversed()
        return byteArrayOf((LONG_LENGTH or bytes.size).toByte()) + bytes.toByteArray()
    }

    private fun pem(der: ByteArray): String {
        val body = Base64.getEncoder().encodeToString(der).chunked(PEM_LINE).joinToString("\n")
        return "-----BEGIN CERTIFICATE REQUEST-----\n$body\n-----END CERTIFICATE REQUEST-----\n"
    }
}
