package ru.restofleet.shared.protocol.rest

import ru.restofleet.shared.kernel.Outcome

/** Нагрузка QR провижининга: адрес API и одноразовый код. [toString] код не раскрывает. */
data class ProvisioningQrPayload(val apiUrl: String, val code: String) {
    override fun toString(): String = "ProvisioningQrPayload(apiUrl=$apiUrl, code=***)"
}

/**
 * QR-регистрация (FR-AG-11, CN-09, реш. 624): `restofleet://provision?v=1&api=<https URL>&code=<код>`, значения —
 * percent-encoding (RFC 3986). Консоль рисует QR из [encode], агент разбирает кадр через [parse].
 */
object ProvisioningQr {
    const val SCHEME = "restofleet"
    const val VERSION = 1
    const val MAX_LENGTH = 512
    const val MAX_API_LENGTH = 256
    private const val PREFIX = "$SCHEME://provision?"
    private val CODE = Regex("^[A-Za-z0-9-]{4,64}$")
    private const val HTTPS = "https://"

    /** Коды ошибок [parse] (агент показывает их в мастере). */
    const val INVALID_QR = "invalid_qr"
    const val UNSUPPORTED_VERSION = "unsupported_version"
    const val API_NOT_HTTPS = "api_not_https"
    const val INVALID_CODE = "invalid_code"

    /** Строка для QR; неверная нагрузка — [IllegalArgumentException] (без значения кода в сообщении). */
    fun encode(payload: ProvisioningQrPayload): String {
        require(isHttpsUrl(payload.apiUrl)) { "api must be an https URL" }
        require(CODE.matches(payload.code)) { "code has invalid format" }
        return "${PREFIX}v=$VERSION&api=${percentEncode(payload.apiUrl)}&code=${percentEncode(payload.code)}"
    }

    fun parse(text: String): Outcome<ProvisioningQrPayload, String> {
        val params = text.takeIf { it.length <= MAX_LENGTH && it.startsWith(PREFIX) }
            ?.let { query(it.removePrefix(PREFIX)) }
        val api = params?.get("api")
        val code = params?.get("code")
        val error = when {
            params == null -> INVALID_QR
            params["v"] != VERSION.toString() -> UNSUPPORTED_VERSION
            api == null -> INVALID_QR
            !isHttpsUrl(api) -> API_NOT_HTTPS
            code == null || !CODE.matches(code) -> INVALID_CODE
            else -> null
        }
        return if (error == null) Outcome.Success(ProvisioningQrPayload(api!!, code!!)) else Outcome.Failure(error)
    }

    private fun isHttpsUrl(url: String): Boolean {
        val host = url.removePrefix(HTTPS).substringBefore('/').substringBefore(':')
        return url.length <= MAX_API_LENGTH && url.startsWith(HTTPS) && host.isNotEmpty() &&
            url.none { it.isWhitespace() || it.code < PRINTABLE_MIN }
    }

    /** Параметры запроса; повтор ключа или неверный `%XX` — `null`. */
    private fun query(text: String): Map<String, String>? {
        val pairs = text.split('&').map { part ->
            val key = part.substringBefore('=')
            val value = percentDecode(part.substringAfter('=', "")) ?: return null
            key to value
        }
        return pairs.toMap().takeIf { it.size == pairs.size }
    }

    private fun percentEncode(value: String): String = buildString {
        value.encodeToByteArray().forEach { byte ->
            val c = byte.toInt().toChar()
            if (byte >= 0 && (c.isLetterOrDigit() || c in UNRESERVED)) {
                append(c)
            } else {
                val code = byte.toInt()
                append('%').append(HEX[(code shr HALF_BYTE) and LOW_BITS]).append(HEX[code and LOW_BITS])
            }
        }
    }

    /** `%XX` → байт UTF-8; неверная последовательность или не-ASCII символ — `null`. */
    private fun percentDecode(value: String): String? {
        val bytes = mutableListOf<Byte>()
        var i = 0
        var valid = true
        while (valid && i < value.length) {
            val c = value[i]
            val hex = value.substring(i + 1, minOf(i + HEX_ESCAPE_LENGTH, value.length))
            when {
                c == '%' && hex.length == 2 && hex.all { it in HEX_DIGITS } -> {
                    bytes += hex.toInt(RADIX_HEX).toByte()
                    i += HEX_ESCAPE_LENGTH
                }
                c == '%' || c.code > ASCII_MAX -> valid = false
                else -> {
                    bytes += c.code.toByte()
                    i++
                }
            }
        }
        return if (valid) bytes.toByteArray().decodeToString() else null
    }

    private const val UNRESERVED = "-._~"
    private const val HEX = "0123456789ABCDEF"
    private const val HEX_DIGITS = "0123456789ABCDEFabcdef"
    private const val ASCII_MAX = 0x7E
    private const val HALF_BYTE = 4
    private const val LOW_BITS = 0xF
    private const val HEX_ESCAPE_LENGTH = 3
    private const val RADIX_HEX = 16
    private const val PRINTABLE_MIN = 0x21
}
