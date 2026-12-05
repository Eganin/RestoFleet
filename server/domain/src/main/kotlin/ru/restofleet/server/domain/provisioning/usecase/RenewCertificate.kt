package ru.restofleet.server.domain.provisioning.usecase

import ru.restofleet.server.domain.audit.AuditActions
import ru.restofleet.server.domain.audit.AuditActor
import ru.restofleet.server.domain.audit.AuditObjects
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.provisioning.CertificateAuthority
import ru.restofleet.server.domain.provisioning.DeviceCertificate
import ru.restofleet.server.domain.provisioning.DeviceCertificateRepository
import ru.restofleet.server.domain.provisioning.IssuedCertificate
import ru.restofleet.server.domain.provisioning.ProvisioningSettings
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * `POST /devices/self/certificate` (Basic устройства, реш. 616): новый ключ — новый CSR — новый сертификат; не чаще
 * раза в [MIN_INTERVAL_MS] (иначе `409 renew_too_soon`; проверка под блокировкой устройства), прежний помечается
 * заменённым. Выведенному устройству —
 * 410; mTLS выключен — `409 mtls_disabled`.
 */
class RenewCertificate(
    private val devices: DeviceRepository,
    private val authority: CertificateAuthority,
    private val certificates: DeviceCertificateRepository,
    private val settings: ProvisioningSettings,
    private val audit: AuditTrail,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(deviceId: DeviceId, csrPem: String): Outcome<IssuedCertificate, ServerError> =
        tx.transactional {
            val now = clock.nowMillis()
            val device = devices.findById(deviceId)
            val current = certificates.currentForUpdate(deviceId)
            val rejected = when {
                settings.mtls == null -> ServerError.Conflict("mtls_disabled")
                device == null -> ServerError.NotFound("device", deviceId.value)
                device.isDecommissioned -> ServerError.DeviceDecommissioned(deviceId.value)
                current != null && now - current.issuedAt < MIN_INTERVAL_MS -> ServerError.Conflict("renew_too_soon")
                else -> null
            }
            if (rejected != null) return@transactional Outcome.Failure(rejected)
            when (val issued = authority.issue(deviceId, csrPem, now)) {
                is Outcome.Failure -> issued
                is Outcome.Success -> {
                    val cert = issued.value
                    certificates.replaceCurrent(deviceId, now)
                    certificates.insert(DeviceCertificate(cert.serial, deviceId, cert.issuedAt, cert.notAfter))
                    audit.record(
                        AuditActor(null, deviceId.value, "device"), AuditActions.CERTIFICATE_ISSUE, AuditObjects.DEVICE,
                        deviceId.value, "Продление сертификата ${deviceId.value}",
                        AuditTrail.details("serial" to cert.serial, "notAfter" to cert.notAfter.toString()),
                    )
                    Outcome.Success(cert)
                }
            }
        }

    private companion object {
        /**
         * Раз в сутки (RV-5, реш. 769): брокер не видит отзыв и замену (CRL у Mosquitto не перечитывается без
         * перезапуска), поэтому число одновременно действующих сертификатов устройства ограничено частотой продления.
         */
        const val MIN_INTERVAL_MS = 24L * 60 * 60 * 1000
    }
}
