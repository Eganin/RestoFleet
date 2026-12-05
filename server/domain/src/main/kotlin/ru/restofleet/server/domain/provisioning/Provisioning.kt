package ru.restofleet.server.domain.provisioning

import ru.restofleet.server.domain.device.DeviceInfo
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.server.domain.shadow.DesiredDefaults
import ru.restofleet.shared.kernel.DeviceId

/** Одноразовый код регистрации (FR-BE-02). В БД — только SHA-256 кода; сам код отдаётся один раз при выпуске. */
data class ProvisioningToken(
    val id: String,
    val tokenHash: String,
    val restaurantId: RestaurantId,
    val role: DeviceRole,
    /** Имя будущего устройства (необязательно), например «Кухня-1». */
    val name: String?,
    val createdAt: Long,
    val expiresAt: Long,
    val usedAt: Long?,
    val deviceId: DeviceId?,
)

/** Заявка на выпуск кодов (`POST /provisioning/tokens`, `:batch`). */
data class IssueTokensRequest(
    val restaurantId: RestaurantId,
    val role: DeviceRole,
    val name: String? = null,
    val count: Int = 1,
)

/** Выпущенный код: [code] показывается один раз. [toString] код не раскрывает. */
data class IssuedToken(
    val id: String,
    val code: String,
    val restaurantId: RestaurantId,
    val role: DeviceRole,
    val name: String?,
    val expiresAt: Long,
) {
    override fun toString(): String =
        "IssuedToken(id=$id, code=***, restaurantId=${restaurantId.value}, role=$role, name=$name, " +
            "expiresAt=$expiresAt)"
}

/** Заявка агента (`POST /provision`, без JWT); [csr] — PEM PKCS#10 для mTLS (FR-AG-13, реш. 616). */
data class ProvisionRequest(
    val code: String,
    val deviceInfo: DeviceInfo,
    val agentVersion: String,
    val csr: String? = null,
) {
    override fun toString(): String =
        "ProvisionRequest(code=***, deviceInfo=$deviceInfo, agentVersion=$agentVersion, csr=${csr?.let { "<pem>" }})"
}

/** Адрес брокера, который агент получает при провижининге (TLS 8883; host — как его видит устройство). */
data class BrokerEndpoint(val host: String, val port: Int)

/**
 * Учётка нового устройства: [password] отдаётся один раз (P9). [restaurantCode] и [restaurantName] — чтобы мастер и
 * статус агента показывали ресторан по-человечески (V-5). [toString] пароль не раскрывает.
 */
data class ProvisionedDevice(
    val deviceId: DeviceId,
    val password: String,
    val restaurantId: RestaurantId,
    val role: DeviceRole,
    val broker: BrokerEndpoint,
    val restaurantCode: String? = null,
    val restaurantName: String? = null,
    /** PEM-цепочка сертификата устройства (только при CSR и включённом mTLS). */
    val certificate: String? = null,
    /** Адрес mTLS-листенера (сертификат + пароль DynSec, реш. 630). */
    val mtls: BrokerEndpoint? = null,
) {
    override fun toString(): String =
        "ProvisionedDevice(deviceId=${deviceId.value}, password=***, restaurantId=${restaurantId.value}, role=$role, " +
            "broker=$broker, restaurantCode=$restaurantCode, certificate=${certificate?.let { "<pem>" }}, mtls=$mtls)"
}

/** Настройки провижининга из конфигурации `server:app`. */
data class ProvisioningSettings(
    /** Публичный адрес брокера для агентов (стенд: `10.0.2.2:8883` для эмулятора). */
    val broker: BrokerEndpoint,
    val tokenTtlMillis: Long = DEFAULT_TOKEN_TTL_MS,
    /** `desired` нового устройства по роли (реш. 425): из конфига `server:app`. */
    val desired: DesiredDefaults = DesiredDefaults(),
    /** mTLS-листенер для агентов (реш. 616, 630); `null` — mTLS выключен, CSR игнорируется. */
    val mtls: BrokerEndpoint? = null,
) {
    companion object {
        /** TTL кода — 24 ч (FR-BE-02). */
        const val DEFAULT_TOKEN_TTL_MS: Long = 24L * 60 * 60 * 1000

        /** Предел пакетного выпуска (`tokens:batch`, симулятор). */
        const val MAX_BATCH = 1_000
    }
}

/** Нормализация введённого кода: регистр, пробелы и дефисы не важны (код вводят руками в мастере агента). */
object ProvisioningCode {
    fun normalize(raw: String): String = raw.filterNot { it == '-' || it.isWhitespace() }.uppercase()
}

/**
 * Порт кодов регистрации. [redeem] — атомарное погашение одним запросом
 * (`UPDATE … SET used_at = now WHERE token_hash = ? AND used_at IS NULL AND expires_at > now RETURNING`): из двух
 * одновременных попыток побеждает одна. Вызывается только внутри транзакции.
 */
interface TokenRepository {
    suspend fun insertAll(tokens: List<ProvisioningToken>)

    suspend fun redeem(tokenHash: String, now: Long): ProvisioningToken?

    suspend fun findByHash(tokenHash: String): ProvisioningToken?

    suspend fun attachDevice(tokenId: String, deviceId: DeviceId)
}
