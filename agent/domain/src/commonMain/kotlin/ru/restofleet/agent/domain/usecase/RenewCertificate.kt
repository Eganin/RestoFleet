package ru.restofleet.agent.domain.usecase

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ru.restofleet.agent.domain.certificate.CertificateRenewalPolicy
import ru.restofleet.agent.domain.certificate.RenewalDecision
import ru.restofleet.agent.domain.certificate.RenewalOutcome
import ru.restofleet.agent.domain.model.MtlsCredentials
import ru.restofleet.agent.domain.port.BrokerSettings
import ru.restofleet.agent.domain.port.CertificateApi
import ru.restofleet.agent.domain.port.ClientKeySource
import ru.restofleet.agent.domain.port.CredentialStore
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.Outcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * Продление клиентского сертификата (FR-AG-13, ДМ11.2): осталось меньше трети срока ([CertificateRenewalPolicy]) —
 * новый ключ в свободном слоте, CSR, `POST /devices/self/certificate` по Basic устройства, сохранение сертификата
 * вместе со слотом ключа (смена учётки перезапускает MQTT-сессию уже с новым сертификатом). Сбой продления ничего не
 * ломает: действующий сертификат и ключ остаются, сессия работает по ним или по паролю. Попытки — не чаще
 * [minAttemptIntervalMs] (вызывает сторож раз в 15 мин; сервер сам ограничивает «раз в час»). Сбой порта изолируется
 * (канон 78).
 */
class RenewCertificate(
    private val store: CredentialStore,
    private val keys: ClientKeySource,
    private val api: CertificateApi,
    private val clock: Clock,
    val minAttemptIntervalMs: Long = DEFAULT_MIN_ATTEMPT_INTERVAL_MS,
) {
    private val mutex = Mutex()
    private var lastAttemptAt: Long? = null

    @Suppress("TooGenericExceptionCaught") // изоляция сбоя порта (канон 78)
    suspend operator fun invoke(): RenewalOutcome = mutex.withLock {
        try {
            renew()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            RenewalOutcome.Failed("exception:${e::class.simpleName}")
        } catch (e: Exception) {
            RenewalOutcome.Failed("exception:${e::class.simpleName ?: "Unknown"}")
        }
    }

    private suspend fun renew(): RenewalOutcome {
        val settings = store.load()
        val mtls = settings?.mtls ?: return RenewalOutcome.NotEnrolled
        val now = clock.nowMillis()
        val certificate = mtls.certificate
        val decision = CertificateRenewalPolicy.decide(certificate.notBefore, certificate.notAfter, now)
        val last = lastAttemptAt
        return when {
            decision == RenewalDecision.NOT_DUE -> RenewalOutcome.NotDue
            last != null && now - last < minAttemptIntervalMs -> RenewalOutcome.Throttled
            settings.apiBaseUrl == null -> RenewalOutcome.Failed(NO_API_URL)
            else -> {
                lastAttemptAt = now
                attempt(settings, mtls, settings.apiBaseUrl)
            }
        }
    }

    private suspend fun attempt(settings: BrokerSettings, mtls: MtlsCredentials, baseUrl: String): RenewalOutcome {
        val request = keys.newKey(settings.deviceId.value, mtls.keyAlias)
        return when (val issued = api.renew(baseUrl, settings.deviceId, settings.password, request.csrPem)) {
            is Outcome.Failure -> RenewalOutcome.Failed(issued.error.code)
            is Outcome.Success -> {
                store.save(settings.copy(mtls = mtls.copy(certificate = issued.value, keyAlias = request.alias)))
                RenewalOutcome.Renewed(issued.value.notAfter)
            }
        }
    }

    companion object {
        const val DEFAULT_MIN_ATTEMPT_INTERVAL_MS = 24 * 60 * 60_000L
        const val NO_API_URL = "no_api_url"
    }
}
