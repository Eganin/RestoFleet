package ru.restofleet.agent.data.mtls

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import ru.restofleet.agent.data.mqtt.MqttError
import ru.restofleet.agent.domain.model.ClientKeyRequest
import ru.restofleet.agent.domain.port.ClientKeySource
import ru.restofleet.shared.kernel.Outcome
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.KeyManagerFactory

/** Хранилище пар ключей EC P-256 по слотам; в проде — AndroidKeyStore, в тестах — программное. */
interface KeyEntries {
    /** Создаёт (перезаписывает) пару в слоте [alias], возвращает открытый ключ. */
    fun generate(alias: String): PublicKey
    fun privateKey(alias: String): PrivateKey?
    fun publicKey(alias: String): PublicKey?
}

/**
 * AndroidKeyStore: EC P-256 только для подписи, ключ неэкспортируемый (FR-AG-13). Дайджесты — `NONE` и `SHA-256`
 * (RV-8, реш. 775): CSR подписывается `SHA256withECDSA`, а TLS-клиент подписывает `CertificateVerify` готовым хэшем
 * (`NONEwithECDSA`) — без `DIGEST_NONE` хранилище отклонило бы подпись и рукопожатие с mTLS-листенером. Robolectric
 * хранилище не эмулирует — тестируется [spec], живой путь — в ДМ17.
 */
class AndroidKeyEntries : KeyEntries {
    private val store: KeyStore get() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    override fun generate(alias: String): PublicKey =
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            .apply { initialize(spec(alias)) }
            .generateKeyPair().public

    override fun privateKey(alias: String): PrivateKey? = store.getKey(alias, null) as? PrivateKey

    override fun publicKey(alias: String): PublicKey? = store.getCertificate(alias)?.publicKey

    companion object {
        private const val PROVIDER = "AndroidKeyStore"
        private const val CURVE = "secp256r1"

        /** Спецификация ключа слота mTLS. */
        fun spec(alias: String): KeyGenParameterSpec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
            .build()
    }
}

/**
 * Клиентский ключ mTLS (ДМ11.2): два слота ([SLOT_A]/[SLOT_B]) — новый ключ создаётся в слоте, отличном от
 * действующего, поэтому сбой продления не трогает рабочий ключ; CSR — [CsrBuilder], подпись делает хранилище.
 * [keyManagerFactory] — ключ слота и цепочка из учётки для TLS (листовой сертификат обязан быть от этого ключа).
 */
class KeystoreClientKey(
    private val entries: KeyEntries,
    private val dispatcher: CoroutineDispatcher,
) : ClientKeySource {
    override suspend fun newKey(commonName: String, activeAlias: String?): ClientKeyRequest = withContext(dispatcher) {
        val alias = if (activeAlias == SLOT_A) SLOT_B else SLOT_A
        val public = entries.generate(alias)
        val key = checkNotNull(entries.privateKey(alias)) { "generated key is missing" }
        val csr = CsrBuilder.build(commonName, public.encoded) { data ->
            Signature.getInstance(SIGNATURE).run {
                initSign(key)
                update(data)
                sign()
            }
        }
        ClientKeyRequest(alias, csr)
    }

    /** Ошибки — коды для статуса сессии; ключ при этом не теряется, сессия идёт по паролю (реш. 705). */
    fun keyManagerFactory(alias: String, chainPem: String): Outcome<KeyManagerFactory, MqttError> {
        val key = entries.privateKey(alias)
        val chain = key?.let { CertificateChain.parse(chainPem) }
        val problem = problemOf(alias, key, chain)
        return if (key == null || chain == null || problem != null) {
            Outcome.Failure(MqttError.Failed(problem ?: KEY_MISSING))
        } else {
            Outcome.Success(ClientKeyManagers.factory(alias, key, chain))
        }
    }

    /** RV-9 (реш. 776): та же проверка, что у [keyManagerFactory], — по коду агент сразу запрашивает сертификат. */
    override fun keyProblem(alias: String, chainPem: String): String? {
        val key = entries.privateKey(alias)
        return problemOf(alias, key, key?.let { CertificateChain.parse(chainPem) })
    }

    private fun problemOf(alias: String, key: PrivateKey?, chain: List<X509Certificate>?): String? = when {
        key == null -> KEY_MISSING
        chain == null -> CHAIN_INVALID
        // Сравнение по кодировке: ключ хранилища и ключ сертификата — разные реализации (RV-8)
        !chain.first().publicKey.encoded.contentEquals(entries.publicKey(alias)?.encoded) -> KEY_MISMATCH
        else -> null
    }

    companion object {
        const val SLOT_A = "rf_mtls_a"
        const val SLOT_B = "rf_mtls_b"
        const val KEY_MISSING = "mtls_key_missing"
        const val CHAIN_INVALID = "mtls_chain_invalid"
        const val KEY_MISMATCH = "mtls_key_mismatch"
        private const val SIGNATURE = "SHA256withECDSA"
    }
}
