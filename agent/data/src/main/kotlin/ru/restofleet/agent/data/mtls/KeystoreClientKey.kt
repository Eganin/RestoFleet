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
 * AndroidKeyStore: EC P-256 только для подписи SHA-256, ключ неэкспортируемый (FR-AG-13). Robolectric хранилище не
 * эмулирует — класс тонкий, проверяется живым путём в ДМ17.
 */
class AndroidKeyEntries : KeyEntries {
    private val store: KeyStore get() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    override fun generate(alias: String): PublicKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        return KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER)
            .apply { initialize(spec) }
            .generateKeyPair().public
    }

    override fun privateKey(alias: String): PrivateKey? = store.getKey(alias, null) as? PrivateKey

    override fun publicKey(alias: String): PublicKey? = store.getCertificate(alias)?.publicKey

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val CURVE = "secp256r1"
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
        return when {
            key == null -> Outcome.Failure(MqttError.Failed(KEY_MISSING))
            chain == null -> Outcome.Failure(MqttError.Failed(CHAIN_INVALID))
            chain.first().publicKey != entries.publicKey(alias) -> Outcome.Failure(MqttError.Failed(KEY_MISMATCH))
            else -> Outcome.Success(ClientKeyManagers.factory(alias, key, chain))
        }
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
