package ru.restofleet.agent.data.mqtt

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.shared.kernel.Outcome
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory
import kotlin.coroutines.cancellation.CancellationException

/**
 * Что нужно сессии до подключения: учётка и CA. CA берётся только из [CaSource] (fail closed): нет источника
 * `ca_missing`, битый PEM `ca_invalid`; системное хранилище доверия не подмешивается.
 */
internal class SessionPrerequisites(
    private val credentials: CredentialStore,
    private val caSource: CaSource,
    private val log: (String) -> Unit,
    private val clientKeys: ClientKeyMaterial? = null,
) {
    /**
     * Учётка для подключения и клиентский ключ (ДМ11.2): действующий сертификат и ключ — учётка как есть и
     * `KeyManagerFactory` (mTLS-листенер); сертификата нет, истёк или ключ не годится — учётка без `mtls` и `null`
     * (парольный листенер, реш. 705). Отказ ключа пишется в лог только кодом.
     */
    fun listener(settings: BrokerSettings, now: Long): Pair<BrokerSettings, KeyManagerFactory?> {
        val mtls = MqttSessionConfigFactory.listener(settings, now)
        val keys = mtls?.let { clientKeys?.keyManagerFactory(it.keyAlias, it.certificate.chainPem) }
        if (keys is Outcome.Failure) log("mtls key unavailable: ${keys.error}")
        return when (keys) {
            is Outcome.Success -> settings to keys.value
            else -> settings.copy(mtls = null) to null
        }
    }

    /**
     * Учётки нет — `not_configured` (ждать провижининга). Хранилище бросило (временный сбой Keystore и любой другой) —
     * `credentials_unavailable`: запись цела, чтение повторяется по паузе (решение 174). В лог идёт только класс сбоя.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // изоляция сбоя хранилища (канон 78)
    suspend fun settings(): Outcome<BrokerSettings, MqttError> =
        try {
            credentials.load()?.let { Outcome.Success(it) } ?: Outcome.Failure(MqttError.NotConfigured)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Outcome.Failure(MqttError.CredentialsUnavailable)
        } catch (e: Exception) {
            log("credentials load failed: ${e::class.java.simpleName}")
            Outcome.Failure(MqttError.CredentialsUnavailable)
        }

    fun trust(): Outcome<TrustManagerFactory, MqttError> {
        val pem = caSource.pem() ?: return Outcome.Failure(MqttError.CaMissing)
        return when (val trust = CaTrust.trustManagerFactory(pem)) {
            is Outcome.Success -> trust
            is Outcome.Failure -> Outcome.Failure(MqttError.CaInvalid)
        }
    }
}
