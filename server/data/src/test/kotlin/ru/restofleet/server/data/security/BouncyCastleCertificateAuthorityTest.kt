package ru.restofleet.server.data.security

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.openssl.jcajce.JcaPKCS8Generator
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import org.junit.Assume
import org.junit.Test
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.Date

/** CA устройств (реш. 616): P-256, проверка подписи, CN = deviceId, clientAuth, срок, цепочка. */
class BouncyCastleCertificateAuthorityTest {
    private val caKeys = ec()
    private val caCert = JcaX509v3CertificateBuilder(
        X500Name("CN=Test Device CA"), BigInteger.ONE, Date(0), Date(NOW + YEAR), X500Name("CN=Test Device CA"),
        caKeys.public,
    ).addExtension(Extension.basicConstraints, true, BasicConstraints(0))
        .build(JcaContentSignerBuilder("SHA256withECDSA").build(caKeys.private))
    private val ca = BouncyCastleCertificateAuthority.fromPem(pem(caCert), pkcs8(caKeys), validityDays = 90)
    private val device = DeviceId.parse("d-01J9ZK2M4Q")!!

    private fun ec(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()

    private fun csr(keys: KeyPair, algorithm: String = "SHA256withECDSA", cn: String = "agent-chosen") =
        pem(
            JcaPKCS10CertificationRequestBuilder(X500Name("CN=$cn"), keys.public)
                .build(JcaContentSignerBuilder(algorithm).build(keys.private)),
        )

    @Test
    fun issuesAClientCertificateForTheDeviceIdSignedByTheCa() {
        val issued = (ca.issue(device, csr(ec()), NOW) as Outcome.Success).value
        val chain = PEMParser(StringReader(issued.pemChain)).use { generateSequence { it.readObject() }.toList() }
        val leaf = chain.first() as X509CertificateHolder
        val x509 = JcaX509CertificateConverter().getCertificate(leaf)

        assertThat(chain).hasSize(2)
        assertThat((chain[1] as X509CertificateHolder).subject).isEqualTo(caCert.subject)
        x509.verify(caKeys.public)
        assertThat(leaf.subject.toString()).isEqualTo("O=RestoFleet,CN=d-01J9ZK2M4Q")
        assertThat(x509.extendedKeyUsage).containsExactly(KeyPurposeId.id_kp_clientAuth.id)
        assertThat(x509.basicConstraints).isEqualTo(-1)
        assertThat(issued.notAfter - NOW).isEqualTo(90L * DAY)
        assertThat(leaf.notAfter.time).isEqualTo(NOW + 90L * DAY)
        assertThat(BigInteger(issued.serial, 16).bitLength()).isEqualTo(128)
        assertThat(issued.toString()).doesNotContain("BEGIN")
    }

    @Test
    fun theSharedFixtureCsrOfTheAgentIsAccepted() {
        // Общая фикстура для потока C (ДМ11): CSR P-256 с чужим CN
        val fixture = File(System.getProperty("fixturesDir"), "csr-p256.pem").readText()
        val issued = ca.issue(device, fixture, NOW) as Outcome.Success

        assertThat(issued.value.pemChain).contains("BEGIN CERTIFICATE")
    }

    @Test
    fun loadsTheSec1KeyThatMakeCaWrites() {
        // Ключ как у deploy/certs/make-ca.sh (`openssl ecparam -genkey -noout`): создаётся в тесте, в git не попадает
        val dir = kotlin.io.path.createTempDirectory("rf-device-ca").toFile()
        try {
            val key = File(dir, "device-ca.key")
            val made = runCatching {
                ProcessBuilder("openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", key.path)
                    .redirectErrorStream(true).start().waitFor()
            }.getOrNull()
            Assume.assumeTrue("openssl is not available", made == 0)
            val sec1 = BouncyCastleCertificateAuthority.fromPem(pem(caCert), key.readText(), validityDays = 1)

            assertThat(key.readText()).contains("BEGIN EC PRIVATE KEY")
            assertThat(sec1.issue(device, csr(ec()), NOW)).isInstanceOf(Outcome.Success::class.java)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun refusalsTable() {
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val p384 = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp384r1")) }
            .generateKeyPair()
        val valid = csr(ec())
        val tampered = valid.lines().let { lines ->
            // Меняем байт внутри подписи (последняя строка base64 перед END)
            val i = lines.indexOfLast { it.startsWith("-----END") } - 1
            val line = lines[i]
            val flipped = line.substring(0, 2) + (if (line[2] == 'A') 'B' else 'A') + line.substring(3)
            lines.toMutableList().apply { this[i] = flipped }.joinToString("\n")
        }
        val cases = listOf(
            "empty" to ("" to "invalid"),
            "garbage" to ("hello" to "invalid"),
            "certificate instead of csr" to (pem(caCert) to "invalid"),
            "rsa" to (csr(rsa, "SHA256withRSA") to "unsupported_key"),
            "p384" to (csr(p384, "SHA384withECDSA") to "unsupported_key"),
            "bad signature" to (tampered to "bad_signature"),
        )
        cases.forEach { (name, case) ->
            assertWithMessage(name).that(ca.issue(device, case.first, NOW))
                .isEqualTo(Outcome.Failure(ServerError.Validation("csr", case.second)))
        }
    }

    /** Ключ CA в PKCS#8 (`PRIVATE KEY`); формат SEC1 (`EC PRIVATE KEY`, как пишет `make-ca.sh`) — та же ветка BC. */
    private fun pkcs8(keys: KeyPair): String = pem(JcaPKCS8Generator(keys.private, null).generate())

    private fun pem(value: Any): String = StringWriter().also { out -> JcaPEMWriter(out).use { it.writeObject(value) } }
        .toString()

    private companion object {
        const val NOW = 1_795_000_000_000L
        const val DAY = 24L * 60 * 60 * 1000
        const val YEAR = 365 * DAY
    }
}
