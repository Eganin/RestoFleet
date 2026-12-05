package ru.restofleet.agent.data.mtls

import com.google.common.truth.Truth.assertThat
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.style.IETFUtils
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.junit.Test
import java.io.StringReader
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** CSR, собранный вручную, принимает BouncyCastle (тот же разбор, что у `BouncyCastleCertificateAuthority` ДМ3). */
class CsrBuilderTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()

    private fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withECDSA").run {
        initSign(pair.private)
        update(data)
        sign()
    }

    private fun parse(pem: String): PKCS10CertificationRequest =
        PEMParser(StringReader(pem)).use { it.readObject() as PKCS10CertificationRequest }

    @Test
    fun csrIsAValidPkcs10WithSignatureSubjectAndKey() {
        val pem = CsrBuilder.build("d-kitchen-1", pair.public.encoded, ::sign)

        assertThat(pem).startsWith("-----BEGIN CERTIFICATE REQUEST-----\n")
        val csr = parse(pem)
        val verifier = JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo)
        assertThat(csr.isSignatureValid(verifier)).isTrue()
        assertThat(IETFUtils.valueToString(csr.subject.getRDNs(BCStyle.CN).single().first.value))
            .isEqualTo("d-kitchen-1")
        assertThat(csr.subjectPublicKeyInfo.encoded).isEqualTo(pair.public.encoded)
        assertThat(csr.signatureAlgorithm.algorithm.id).isEqualTo("1.2.840.10045.4.3.2")
        assertThat(csr.attributes).isEmpty()
    }

    @Test
    fun longNamesUseLongFormLengths() {
        val name = "x".repeat(300)

        val csr = parse(CsrBuilder.build(name, pair.public.encoded, ::sign))

        assertThat(IETFUtils.valueToString(csr.subject.getRDNs(BCStyle.CN).single().first.value)).isEqualTo(name)
        assertThat(csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo))).isTrue()
    }

    @Test
    fun tamperedSignatureIsRejected() {
        val csr = parse(CsrBuilder.build("d-1", pair.public.encoded) { sign("other".toByteArray()) })

        assertThat(csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo))).isFalse()
    }
}
