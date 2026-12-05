package ru.restofleet.agent.domain.model

/** Нагрузка QR провижининга (FR-AG-11, реш. 624): адрес API и одноразовый код; `toString` код не выводит. */
data class QrProvisioning(val apiUrl: String, val code: String) {
    override fun toString(): String = "QrProvisioning(apiUrl=$apiUrl, code=***)"
}

/**
 * Кадр камеры — плоскость яркости (Y) YUV: [width]×[height], строка [rowStride] байт. Массив, поэтому сравнение по
 * ссылке не нужно: кадр живёт только на время разбора.
 */
class LumaFrame(val data: ByteArray, val width: Int, val height: Int, val rowStride: Int)
