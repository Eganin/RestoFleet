package ru.restofleet.agent.data.mtls

import com.google.common.truth.Truth.assertThat
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.junit.Test
import java.io.StringReader

/**
 * Фикстура CSR агента (реш. 709): собрана [CsrBuilder], заявка A — взять её в `docs/protocol/fixtures/csr-p256.pem`
 * для теста `BouncyCastleCertificateAuthority`. Тест держит файл валидным.
 */
class CsrFixtureTest {
    @Test
    fun agentCsrFixtureIsAValidEcP256Request() {
        val pem = checkNotNull(javaClass.getResource("/fixtures/csr-p256-agent.pem")).readText()

        val csr = PEMParser(StringReader(pem)).use { it.readObject() as PKCS10CertificationRequest }

        assertThat(csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo))).isTrue()
        assertThat(csr.subjectPublicKeyInfo.algorithm.parameters.toString()).isEqualTo("1.2.840.10045.3.1.7")
        assertThat(pem).doesNotContain("PRIVATE")
    }
}
