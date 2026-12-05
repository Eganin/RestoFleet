package ru.restofleet.server.domain.provisioning

import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * Выпущенный сертификат устройства (FR-BE-03, реш. 616): [pemChain] — сертификат + CA устройств, [serial] — hex
 * 128 бит. [toString] PEM не печатает.
 */
data class IssuedCertificate(
    val serial: String,
    val deviceId: DeviceId,
    val pemChain: String,
    val issuedAt: Long,
    val notAfter: Long,
) {
    override fun toString(): String =
        "IssuedCertificate(serial=$serial, deviceId=${deviceId.value}, issuedAt=$issuedAt, notAfter=$notAfter)"
}

/** Строка `device_certificates`: [replacedAt] — заменён продлением, [revokedAt] — отозван выводом устройства. */
data class DeviceCertificate(
    val serial: String,
    val deviceId: DeviceId,
    val issuedAt: Long,
    val notAfter: Long,
    val replacedAt: Long? = null,
    val revokedAt: Long? = null,
)

/**
 * Порт CA устройств (реш. 616): только EC P-256, подпись CSR проверяется, `CN` ставится = [deviceId] (что прислал
 * агент — игнорируется), EKU `clientAuth`, срок — из конфигурации. Отказ — [ServerError.Validation] поля `csr`
 * (`invalid`, `bad_signature`, `unsupported_key`).
 */
interface CertificateAuthority {
    fun issue(deviceId: DeviceId, csrPem: String, now: Long): Outcome<IssuedCertificate, ServerError>
}

/** Порт `device_certificates`. Только в транзакции. */
interface DeviceCertificateRepository {
    suspend fun insert(certificate: DeviceCertificate)

    /** Последний не заменённый и не отозванный сертификат устройства. */
    suspend fun current(deviceId: DeviceId): DeviceCertificate?

    /**
     * То же, но под блокировкой строки устройства до конца транзакции (RV-5, реш. 769): два параллельных продления не
     * проходят проверку интервала оба.
     */
    suspend fun currentForUpdate(deviceId: DeviceId): DeviceCertificate?

    /** Пометить действующие сертификаты устройства заменёнными (продление). */
    suspend fun replaceCurrent(deviceId: DeviceId, at: Long)

    /** Отозвать все сертификаты устройства (вывод из эксплуатации); число отозванных. */
    suspend fun revokeAll(deviceId: DeviceId, at: Long): Int
}

/** Итог сверки `dynsec-sync`: сколько ролей ресторанов и устройств приведено к БД, сколько операций отклонено. */
data class BrokerSyncReport(val restaurants: Int, val active: Int, val disabled: Int, val failures: Int)
