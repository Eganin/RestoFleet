package ru.restofleet.agent.data.mtls

import android.security.keystore.KeyProperties
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.tls.HeldCertificate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ru.restofleet.shared.kernel.Outcome
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec

/**
 * RV-8 (ДМ18): параметры ключа mTLS в AndroidKeyStore. TLS-клиент (Conscrypt) подписывает `CertificateVerify` готовым
 * хэшем — `NONEwithECDSA`; ключ без `DIGEST_NONE` такую подпись отклонил бы, и рукопожатие с 8884 не прошло бы, хотя
 * CSR (`SHA256withECDSA`) подписывается. Само хранилище Robolectric не эмулирует — проверяется спецификация ключа.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class AndroidKeyEntriesSpecTest {

    @Test
    fun mtlsKeyAllowsRawTlsSignaturesAndSha256CsrOnP256() {
        val spec = AndroidKeyEntries.spec("rf_mtls_a")

        assertThat(spec.keystoreAlias).isEqualTo("rf_mtls_a")
        assertThat(spec.purposes).isEqualTo(KeyProperties.PURPOSE_SIGN)
        assertThat(spec.digests.toList()).containsExactly(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
        assertThat((spec.algorithmParameterSpec as ECGenParameterSpec).name).isEqualTo("secp256r1")
        assertThat(spec.isUserAuthenticationRequired).isFalse()
    }

    @Test
    fun keyAndCertificateMatchByEncodingAcrossKeyImplementations() = runBlocking {
        // Открытый ключ AndroidKeyStore и ключ из X.509 цепочки — разные классы: `equals` между ними ненадёжен
        val software = SoftwareKeyEntries()
        val foreignClass = object : KeyEntries by software {
            override fun publicKey(alias: String): PublicKey? = software.publicKey(alias)?.let(::OpaquePublicKey)

            override fun privateKey(alias: String): PrivateKey? = software.privateKey(alias)
        }
        val key = KeystoreClientKey(foreignClass, Dispatchers.Unconfined)
        val alias = key.newKey("d-1", null).alias
        val ca = HeldCertificate.Builder().certificateAuthority(0).ecdsa256().build()
        val leaf = HeldCertificate.Builder().keyPair(software.pairs.getValue(alias)).commonName("d-1").signedBy(ca)
            .build()

        assertThat(key.keyManagerFactory(alias, leaf.certificatePem() + ca.certificatePem()))
            .isInstanceOf(Outcome.Success::class.java)
    }

    private class OpaquePublicKey(private val inner: PublicKey) : PublicKey {
        override fun getAlgorithm(): String = inner.algorithm

        override fun getFormat(): String = inner.format

        override fun getEncoded(): ByteArray = inner.encoded
    }
}
