package ru.restofleet.shared.protocol.rest

import kotlinx.serialization.Serializable
import ru.restofleet.shared.protocol.dto.DeviceInfoDto

/**
 * `POST /api/v1/provision` (без JWT, rate limit): погашение одноразового кода (FR-AG-10, реш. 210, 222). [csr] — PEM
 * PKCS#10 ключа EC P-256 из AndroidKeyStore (FR-AG-13, реш. 616): есть — в ответе сертификат для mTLS-листенера.
 * [toString] не раскрывает код и CSR.
 */
@Serializable
data class ProvisionRequestDto(
    val code: String,
    val deviceInfo: DeviceInfoDto,
    val agentVersion: String,
    val csr: String? = null,
) {
    override fun toString(): String =
        "ProvisionRequestDto(code=***, deviceInfo=$deviceInfo, agentVersion=$agentVersion, " +
            "csr=${csr?.let { PEM_MARK }})"
}

/**
 * Ответ на успешный провижининг. [password] отдаётся один раз (на бэкенде хранится bcrypt-хэш, P9); [role] —
 * `kitchen` | `hall` | `assembly`, задана при выпуске кода (реш. 210). [toString] пароль не раскрывает.
 */
@Serializable
data class ProvisionResponseDto(
    val deviceId: String,
    val password: String,
    val restaurantId: String,
    val role: String,
    val mqtt: MqttEndpointDto,
    /** Код и название ресторана для мастера и статуса агента (V-5, П); агент К их не читает. */
    val restaurantCode: String? = null,
    val restaurantName: String? = null,
    /** PEM-цепочка «сертификат устройства + device-ca» (только если в запросе был `csr`, реш. 616). */
    val certificate: String? = null,
    /**
     * Листенер mTLS (8884 на стенде, наружу на VPS — 8883). Вход по нему — сертификат **и** пароль DynSec
     * (реш. 630: брокер иначе не проверяет `disableClient`).
     */
    val mtls: MqttEndpointDto? = null,
) {
    override fun toString(): String =
        "ProvisionResponseDto(deviceId=$deviceId, password=***, restaurantId=$restaurantId, role=$role, mqtt=$mqtt, " +
            "restaurantCode=$restaurantCode, certificate=${certificate?.let { PEM_MARK }}, mtls=$mtls)"
}

/** `POST /api/v1/devices/self/certificate` (Basic устройства): продление при < 1/3 срока, новый ключ — новый CSR. */
@Serializable
data class CertificateRenewRequestDto(val csr: String) {
    override fun toString(): String = "CertificateRenewRequestDto(csr=$PEM_MARK)"
}

/**
 * Выпущенный сертификат: [certificate] — PEM-цепочка, [notAfter] — epoch ms; [mtls] — адрес mTLS-листенера (RV-9,
 * реш. 776): по нему агент, зарегистрированный без сертификата, дозаписывается на mTLS. Нет поля — сервер старше.
 */
@Serializable
data class CertificateDto(val certificate: String, val notAfter: Long, val mtls: MqttEndpointDto? = null) {
    override fun toString(): String = "CertificateDto(certificate=$PEM_MARK, notAfter=$notAfter, mtls=$mtls)"
}

private const val PEM_MARK = "<pem>"

/** Адрес брокера для агента: `mqtt` — TLS + пароль (8883), `mtls` — сертификат + пароль. */
@Serializable
data class MqttEndpointDto(
    val host: String,
    val port: Int,
)
