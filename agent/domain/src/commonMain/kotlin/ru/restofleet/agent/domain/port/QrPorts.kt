package ru.restofleet.agent.domain.port

import ru.restofleet.agent.domain.model.LumaFrame
import ru.restofleet.agent.domain.model.QrProvisioning
import ru.restofleet.shared.kernel.Outcome

/** Разбор строки QR провижининга (`ProvisioningQr` протокола в data); отказ — код (`invalid_qr`, `api_not_https`…). */
fun interface ProvisioningQrParser {
    fun parse(text: String): Outcome<QrProvisioning, String>
}

/** Поиск QR в кадре: текст QR или `null`, если в кадре его нет или он не читается. Не бросает. */
fun interface QrCodeReader {
    fun decode(frame: LumaFrame): String?
}
