package ru.restofleet.agent.domain.usecase

import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.Registration
import ru.restofleet.agent.domain.port.ProvisioningQrParser
import ru.restofleet.shared.kernel.Outcome

/**
 * Регистрация по QR (FR-AG-11, реш. 624): строка QR → адрес API и код ([ProvisioningQrParser]) → обычный [Provision].
 * Нечитаемый QR — `ProvisionError.InvalidQr` с кодом разбора; ни код, ни строка QR не попадают в ошибку.
 */
class ProvisionFromQr(
    private val parser: ProvisioningQrParser,
    private val provision: Provision,
) {
    suspend operator fun invoke(qrText: String): Outcome<Registration, ProvisionError> =
        when (val parsed = parser.parse(qrText)) {
            is Outcome.Failure -> Outcome.Failure(ProvisionError.InvalidQr(parsed.error))
            is Outcome.Success -> provision(parsed.value.apiUrl, parsed.value.code)
        }
}
