package ru.restofleet.agent.data.provisioning

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import ru.restofleet.agent.domain.model.LumaFrame
import ru.restofleet.agent.domain.port.ProvisioningQrParser
import ru.restofleet.agent.domain.port.QrCodeReader
import ru.restofleet.agent.domain.model.QrProvisioning
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.rest.ProvisioningQr

/**
 * Анализатор кадра камеры (FR-AG-11, реш. 624): плоскость Y кадра → ZXing (только QR, `TRY_HARDER`). Нет QR или он
 * не читается — `null`; неверный размер кадра — тоже `null` (кадр пропускается). Текст не логируется: в нём код.
 */
class QrFrameDecoder : QrCodeReader {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
    )

    @Suppress("SwallowedException") // «нет QR в кадре» — обычный исход, не ошибка
    override fun decode(frame: LumaFrame): String? = try {
        val source = PlanarYUVLuminanceSource(
            frame.data, frame.rowStride, frame.height, 0, 0, frame.width, frame.height, false,
        )
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
    } catch (e: ReaderException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}

/** Разбор нагрузки QR провижининга общим `ProvisioningQr` протокола (реш. 624, 639). */
class ProtocolQrParser : ProvisioningQrParser {
    override fun parse(text: String): Outcome<QrProvisioning, String> = when (val parsed = ProvisioningQr.parse(text)) {
        is Outcome.Success -> Outcome.Success(QrProvisioning(parsed.value.apiUrl, parsed.value.code))
        is Outcome.Failure -> parsed
    }
}
