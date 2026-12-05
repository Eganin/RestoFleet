package ru.restofleet.agent.domain.port

import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * Продление клиентского сертификата: `POST {baseUrl}/api/v1/devices/self/certificate` по Basic устройства
 * ([deviceId] и пароль брокера), тело — CSR (FR-BE-03, реш. 616). Не бросает (кроме отмены и `Error`), пароль и CSR не
 * логирует. Отказы — те же коды, что у провижининга ([ProvisionError]).
 */
fun interface CertificateApi {
    suspend fun renew(
        baseUrl: String,
        deviceId: DeviceId,
        password: String,
        csrPem: String,
    ): Outcome<IssuedCertificate, ProvisionError>
}
