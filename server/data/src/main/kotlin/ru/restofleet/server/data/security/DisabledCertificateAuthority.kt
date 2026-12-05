package ru.restofleet.server.data.security

import ru.restofleet.server.domain.common.ServerError
import ru.restofleet.server.domain.provisioning.CertificateAuthority
import ru.restofleet.server.domain.provisioning.IssuedCertificate
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/** mTLS выключен (нет CA устройств в конфигурации): выпуск — `409 mtls_disabled`. */
object DisabledCertificateAuthority : CertificateAuthority {
    override fun issue(deviceId: DeviceId, csrPem: String, now: Long): Outcome<IssuedCertificate, ServerError> =
        Outcome.Failure(ServerError.Conflict("mtls_disabled"))
}
