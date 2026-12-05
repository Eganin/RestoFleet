package ru.restofleet.server.data.security

import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequest
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.provisioning.CertificateAuthority
import ru.restofleet.server.domain.provisioning.IssuedCertificate
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import java.math.BigInteger
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.Date

/**
 * CA устройств (FR-BE-03, BR-06, реш. 616, 630): подписывает CSR агента ключом отдельного корня `device-ca`.
 * - только EC P-256, подпись CSR проверяется;
 * - `CN` = [DeviceId] (что прислал агент — игнорируется), `O=RestoFleet`;
 * - EKU `clientAuth`, `CA:FALSE`, `digitalSignature`, срок [validityDays] (по умолчанию 90 сут), серийный номер
 *   128 бит;
 * - в ответ — PEM-цепочка «сертификат устройства + device-ca».
 * Ключ CA — секрет только бэкенда (`device-ca-key`), в лог и исключения не попадает.
 */
class BouncyCastleCertificateAuthority(
    private val caCertificate: X509CertificateHolder,
    private val caKey: PrivateKey,
    private val validityDays: Long = DEFAULT_VALIDITY_DAYS,
    private val random: SecureRandom = SecureRandom(),
) : CertificateAuthority {
    private val caPem: String = pem(caCertificate)

    override fun issue(deviceId: DeviceId, csrPem: String, now: Long): Outcome<IssuedCertificate, ServerError> {
        val csr = parse(csrPem) ?: return invalid("invalid")
        val problem = when {
            !isP256(csr) -> "unsupported_key"
            !verifies(csr) -> "bad_signature"
            else -> null
        }
        return if (problem != null) invalid(problem) else Outcome.Success(sign(deviceId, csr, now))
    }

    private fun sign(deviceId: DeviceId, csr: PKCS10CertificationRequest, now: Long): IssuedCertificate {
        val serial = BigInteger(SERIAL_BITS, random).setBit(SERIAL_BITS - 1)
        val notAfter = now + validityDays * MS_PER_DAY
        val subject = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.O, ORGANIZATION)
            .addRDN(BCStyle.CN, deviceId.value)
            .build()
        val publicKey = JcaPKCS10CertificationRequest(csr).publicKey
        val utils = JcaX509ExtensionUtils()
        val builder = JcaX509v3CertificateBuilder(
            caCertificate.subject, serial, Date(now - CLOCK_SKEW_MS), Date(notAfter), subject, publicKey,
        )
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_clientAuth))
            .addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(publicKey))
            .addExtension(
                Extension.authorityKeyIdentifier, false,
                utils.createAuthorityKeyIdentifier(caCertificate.subjectPublicKeyInfo),
            )
        val holder = builder.build(JcaContentSignerBuilder(SIGNATURE).build(caKey))
        return IssuedCertificate(serial.toString(HEX), deviceId, pem(holder) + caPem, now, notAfter)
    }

    private fun parse(pem: String): PKCS10CertificationRequest? = try {
        PEMParser(StringReader(pem)).use { it.readObject() as? PKCS10CertificationRequest }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun isP256(csr: PKCS10CertificationRequest): Boolean {
        val algorithm = csr.subjectPublicKeyInfo.algorithm
        return algorithm.algorithm == X9ObjectIdentifiers.id_ecPublicKey &&
            (algorithm.parameters as? ASN1ObjectIdentifier) == X9ObjectIdentifiers.prime256v1
    }

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun verifies(csr: PKCS10CertificationRequest): Boolean = try {
        csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo))
    } catch (e: Exception) {
        // Битая подпись или ключ, который JCA не принимает, — это «подпись не прошла», а не 500
        false
    }

    private fun invalid(reason: String): Outcome<IssuedCertificate, ServerError> =
        Outcome.Failure(ServerError.Validation("csr", reason))

    companion object {
        const val DEFAULT_VALIDITY_DAYS = 90L
        private const val SERIAL_BITS = 128
        private const val HEX = 16
        private const val MS_PER_DAY = 24L * 60 * 60 * 1000
        private const val CLOCK_SKEW_MS = 5L * 60 * 1000
        private const val SIGNATURE = "SHA256withECDSA"
        private const val ORGANIZATION = "RestoFleet"

        /** CA из PEM-файлов: сертификат `device-ca.crt` и ключ (`EC PRIVATE KEY` или PKCS#8). */
        fun fromPem(certificatePem: String, keyPem: String, validityDays: Long): BouncyCastleCertificateAuthority {
            val certificate = PEMParser(StringReader(certificatePem)).use { it.readObject() as? X509CertificateHolder }
                ?: error("device CA certificate is not a PEM certificate")
            val key = PEMParser(StringReader(keyPem)).use { parser ->
                when (val parsed = parser.readObject()) {
                    is PEMKeyPair -> JcaPEMKeyConverter().getPrivateKey(parsed.privateKeyInfo)
                    is PrivateKeyInfo -> JcaPEMKeyConverter().getPrivateKey(parsed)
                    else -> error("device CA key is not a PEM private key")
                }
            }
            return BouncyCastleCertificateAuthority(certificate, key, validityDays)
        }

        private fun pem(certificate: X509CertificateHolder): String = StringWriter().also { out ->
            JcaPEMWriter(out).use { it.writeObject(certificate) }
        }.toString()
    }
}
