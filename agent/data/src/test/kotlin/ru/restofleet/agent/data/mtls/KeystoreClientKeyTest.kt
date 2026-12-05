package ru.restofleet.agent.data.mtls

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.junit.Test
import ru.restofleet.agent.data.mqtt.MqttError
import ru.restofleet.shared.kernel.Outcome
import java.io.StringReader
import java.security.KeyPair
import java.security.SecureRandom
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Спайк ДМ11.0 и ключ агента: ключ из хранилища слотов + цепочка из учётки → `KeyManagerFactory` → живое
 * TLS-рукопожатие с сервером, который требует клиентский сертификат (MockWebServer). AndroidKeyStore в Robolectric
 * нет — хранилище программное ([SoftwareKeyEntries]); путь AndroidKeyStore → HiveMQ проверяется в ДМ17.
 */
class KeystoreClientKeyTest {
    private val entries = SoftwareKeyEntries()
    private val key = KeystoreClientKey(entries, Dispatchers.Unconfined)
    private val deviceCa = HeldCertificate.Builder().certificateAuthority(0).ecdsa256().commonName("device-ca").build()

    private fun issue(pair: KeyPair, cn: String = "d-1"): String {
        val leaf = HeldCertificate.Builder().keyPair(pair).commonName(cn).signedBy(deviceCa).build()
        return leaf.certificatePem() + deviceCa.certificatePem()
    }

    @Test
    fun newKeysAlternateBetweenSlotsAndCsrMatchesTheSlotKey() = runBlocking {
        val first = key.newKey("restofleet-device", null)
        val second = key.newKey("d-1", first.alias)
        val third = key.newKey("d-1", second.alias)

        assertThat(listOf(first.alias, second.alias, third.alias))
            .containsExactly(KeystoreClientKey.SLOT_A, KeystoreClientKey.SLOT_B, KeystoreClientKey.SLOT_A).inOrder()
        val csr = PEMParser(StringReader(second.csrPem)).use { it.readObject() as PKCS10CertificationRequest }
        assertThat(csr.subjectPublicKeyInfo.encoded).isEqualTo(entries.publicKey(second.alias)!!.encoded)
        assertThat(csr.isSignatureValid(JcaContentVerifierProviderBuilder().build(csr.subjectPublicKeyInfo))).isTrue()
    }

    @Test
    fun keyManagerFromTheSlotPassesARealClientAuthHandshake() {
        val alias = runBlocking { key.newKey("d-1", null).alias }
        val chainPem = issue(entries.pairs.getValue(alias))
        val kmf = (key.keyManagerFactory(alias, chainPem) as Outcome.Success).value

        val serverCert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(serverCert)
            .addTrustedCertificate(deviceCa.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory())
            server.requireClientAuth()
            server.enqueue(MockResponse.Builder().body("ok").build())
            server.start()

            val clientTrust = HandshakeCertificates.Builder().addTrustedCertificate(serverCert.certificate).build()
            val context = SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, arrayOf(clientTrust.trustManager), SecureRandom())
            }
            val client = OkHttpClient.Builder()
                .sslSocketFactory(context.socketFactory, clientTrust.trustManager as X509TrustManager)
                .hostnameVerifier { _, _ -> true }
                .build()
            client.newCall(Request.Builder().url(server.url("/")).build()).execute().use {
                assertThat(it.body.string()).isEqualTo("ok")
            }
            val peer = server.takeRequest().handshake!!.peerCertificates.first()
            assertThat(peer.publicKey).isEqualTo(entries.publicKey(alias))
        }
    }

    @Test
    fun certificateOfAnotherKeyIsRejected() = runBlocking {
        val alias = key.newKey("d-1", null).alias
        val foreign = HeldCertificate.Builder().ecdsa256().build().keyPair

        assertThat(key.keyManagerFactory(alias, issue(foreign)))
            .isEqualTo(Outcome.Failure(MqttError.Failed(KeystoreClientKey.KEY_MISMATCH)))
    }

    @Test
    fun missingKeyOrBrokenChainIsReported() = runBlocking {
        assertThat(key.keyManagerFactory(KeystoreClientKey.SLOT_B, "x"))
            .isEqualTo(Outcome.Failure(MqttError.Failed(KeystoreClientKey.KEY_MISSING)))
        val alias = key.newKey("d-1", null).alias
        assertThat(key.keyManagerFactory(alias, "not a pem"))
            .isEqualTo(Outcome.Failure(MqttError.Failed(KeystoreClientKey.CHAIN_INVALID)))
    }

    @Test
    fun keyProblemNamesWhatBreaksTheSessionSoTheAgentRenewsAtOnce() = runBlocking {
        // RV-9 (реш. 776): те же коды, что у keyManagerFactory, — по ним RenewCertificate ремонтирует mTLS
        val alias = key.newKey("d-1", null).alias
        val own = issue(entries.pairs.getValue(alias))

        assertThat(key.keyProblem(alias, own)).isNull()
        assertThat(key.keyProblem(alias, issue(HeldCertificate.Builder().ecdsa256().build().keyPair)))
            .isEqualTo(KeystoreClientKey.KEY_MISMATCH)
        assertThat(key.keyProblem(alias, "not a pem")).isEqualTo(KeystoreClientKey.CHAIN_INVALID)
        assertThat(key.keyProblem(KeystoreClientKey.SLOT_B, own)).isEqualTo(KeystoreClientKey.KEY_MISSING)
    }

    @Test
    fun chainParsingGivesTheLeafValidity() = runBlocking {
        val alias = key.newKey("d-1", null).alias
        val pem = issue(entries.pairs.getValue(alias))

        val issued = CertificateChain.issued(pem)!!

        assertThat(issued.notAfter).isGreaterThan(issued.notBefore)
        assertThat(CertificateChain.parse(pem)).hasSize(2)
        assertThat(CertificateChain.issued("")).isNull()
        assertThat(issued.toString()).doesNotContain("BEGIN")
    }

    @Test
    fun managerAnswersOnlyForItsAliasAndHasNoServerSide() = runBlocking {
        val alias = key.newKey("d-1", null).alias
        val manager = ClientKeyManagers.factory(
            alias, entries.privateKey(alias)!!, CertificateChain.parse(issue(entries.pairs.getValue(alias)))!!,
        ).keyManagers.single() as FixedClientKeyManager

        assertThat(manager.getPrivateKey("other")).isNull()
        assertThat(manager.getCertificateChain("other")).isNull()
        assertThat(manager.getClientAliases("EC", null)).asList().containsExactly(alias)
        assertThat(manager.chooseEngineClientAlias(arrayOf("EC"), null, null)).isEqualTo(alias)
        assertThat(manager.getServerAliases("EC", null)).isNull()
        assertThat(manager.chooseServerAlias("EC", null, null)).isNull()
    }
}
