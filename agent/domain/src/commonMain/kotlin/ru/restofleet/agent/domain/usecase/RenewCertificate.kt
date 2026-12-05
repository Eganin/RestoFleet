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
 * ломает: действующий сертификат и ключ остаются, сессия работает по ним или по паролю. Сбой порта изолируется
 * (канон 78).
 *
 * Самовосстановление mTLS (RV-9, реш. 776): ключ слота пропал, не совпадает с сертификатом или цепочка битая
 * ([ClientKeySource.keyProblem]) — сертификат запрашивается сразу, не дожидаясь срока; учётки без mTLS (сбой ключа при
 * регистрации) с адресом API дозаписываются тем же запросом — адрес листенера берётся из ответа (нет его —
 * [NO_MTLS_ENDPOINT]). Попытки: плановое продление — не чаще [minAttemptIntervalMs] (сторож зовёт раз в 15 мин, сервер
 * сам ограничивает частоту), ремонт и дозапись — не чаще [REPAIR_RETRY_MS] (без них устройство на VPS офлайн).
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
        val settings = store.load() ?: return RenewalOutcome.NotEnrolled
        val mtls = settings.mtls
        val now = clock.nowMillis()
        val urgent = mtls == null || keys.keyProblem(mtls.keyAlias, mtls.certificate.chainPem) != null
        val due = urgent || mtls?.certificate?.let {
            CertificateRenewalPolicy.decide(it.notBefore, it.notAfter, now) != RenewalDecision.NOT_DUE
        } == true
        val baseUrl = settings.apiBaseUrl
        return when {
            mtls == null && baseUrl == null -> RenewalOutcome.NotEnrolled
            !due -> RenewalOutcome.NotDue
            throttled(now, urgent) -> RenewalOutcome.Throttled
            baseUrl == null -> RenewalOutcome.Failed(NO_API_URL)
            else -> {
                lastAttemptAt = now
                attempt(settings, mtls, baseUrl)
            }
        }
    }

    /** Пауза после прошлой попытки: для ремонта и дозаписи — час, для планового продления — сутки. */
    private fun throttled(now: Long, urgent: Boolean): Boolean {
        val last = lastAttemptAt ?: return false
        val interval = if (urgent) REPAIR_RETRY_MS else minAttemptIntervalMs
        return now - last < interval
    }

    private suspend fun attempt(settings: BrokerSettings, mtls: MtlsCredentials?, baseUrl: String): RenewalOutcome {
        val request = keys.newKey(settings.deviceId.value, mtls?.keyAlias)
        return when (val issued = api.renew(baseUrl, settings.deviceId, settings.password, request.csrPem)) {
            is Outcome.Failure -> RenewalOutcome.Failed(issued.error.code)
            is Outcome.Success -> {
                val grant = issued.value
                val host = grant.mtls?.host ?: mtls?.host
                val port = grant.mtls?.port ?: mtls?.port
                if (host == null || port == null) return RenewalOutcome.Failed(NO_MTLS_ENDPOINT)
                store.save(settings.copy(mtls = MtlsCredentials(host, port, grant.certificate, request.alias)))
                RenewalOutcome.Renewed(grant.certificate.notAfter)
            }
        }
    }

    companion object {
        const val DEFAULT_MIN_ATTEMPT_INTERVAL_MS = 24 * 60 * 60_000L
        const val REPAIR_RETRY_MS = 60 * 60_000L
        const val NO_API_URL = "no_api_url"
        const val NO_MTLS_ENDPOINT = "no_mtls_endpoint"
    }
}
