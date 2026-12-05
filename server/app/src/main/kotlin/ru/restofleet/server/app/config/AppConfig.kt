package ru.restofleet.server.app.config

import com.sksamuel.hoplite.ConfigLoaderBuilder
import com.sksamuel.hoplite.ExperimentalHoplite
import com.sksamuel.hoplite.addFileSource
import com.sksamuel.hoplite.addResourceSource
import com.sksamuel.hoplite.sources.EnvironmentVariablesPropertySource

/**
 * Конфигурация бэкенда (hoplite, план 2.4): переменные окружения `RF_…` (`RF_DATABASE_JDBCURL`,
 * `RF_MQTT_HOST`, `RF_RATELIMIT_PROVISIONPERMINUTE`…) → необязательный файл `RF_CONFIG` → `application.yaml` из
 * ресурсов. **Секретов здесь нет** — только пути к файлам с ними (Docker secrets / `deploy/out/…`, реш. 252): значения
 * не попадают ни в окружение, ни в argv, ни в отчёт hoplite.
 */
data class AppConfig(
    val http: HttpSection = HttpSection(),
    val database: DatabaseSection,
    val mqtt: MqttSection,
    val jwt: JwtSection,
    val provisioning: ProvisioningSection = ProvisioningSection(),
    val mtls: MtlsSection = MtlsSection(),
    val polling: PollingSection = PollingSection(),
    val auth: AuthSection = AuthSection(),
    val rateLimit: RateLimitSection = RateLimitSection(),
    val jobs: JobsSection = JobsSection(),
    val alerts: AlertsSection = AlertsSection(),
    val incidents: IncidentsSection = IncidentsSection(),
    /** `desired` нового устройства по ролям `kitchen`, `hall`, `assembly` (реш. 425); нет роли — умолчание без проб. */
    val desired: Map<String, RoleDesiredSection> = emptyMap(),
    /**
     * Брать ли умолчания ролей [desired] (цели проверок стенда `10.0.2.2:1844x`, пакеты-заглушки). VPS-профиль ставит
     * `RF_DESIREDSTAND=false` (V-2, реш. 798): роли стартуют без целей и отслеживаемых приложений, их задаёт
     * администратор профилями ролей в Desktop-консоли.
     */
    val desiredStand: Boolean = true,
    /** Каталог секретов для `seed` (`passwordSecret` в `users.yaml`): в контейнере — `/run/secrets`. */
    val secretsDir: String = "/run/secrets",
)

data class HttpSection(val host: String = "0.0.0.0", val port: Int = 8080, val maxBodyBytes: Long = 1_048_576)

data class DatabaseSection(
    val jdbcUrl: String,
    val user: String,
    val passwordFile: String,
    val maxPoolSize: Int = 10,
)

/** Брокер — только TLS с CA стенда ([caFile] обязателен; TCP без TLS — только тесты `server:data`, реш. 232). */
data class MqttSection(
    val host: String,
    val port: Int = 8883,
    val username: String = "backend",
    val clientId: String = "backend",
    val passwordFile: String,
    val caFile: String,
    /**
     * Пароль учётки `<username>-sync` (CLI `dynsec-sync`, реш. 761): у сверки своя учётка DynSec с ролью
     * `backend-sync`, потому что клиент `backend` привязан к clientId `backend` и вытеснял бы работающий бэкенд.
     */
    val syncPasswordFile: String = "/run/secrets/backend-sync-mqtt-password",
)

data class JwtSection(
    val secretFile: String,
    val issuer: String = "restofleet",
    val audience: String = "restofleet-api",
    val accessTtlMinutes: Long = 15,
)

/** Адрес брокера, который агент получает в ответе `/provision` (эмулятор стенда: `10.0.2.2:8883`). */
data class ProvisioningSection(
    val brokerHost: String = "10.0.2.2",
    val brokerPort: Int = 8883,
    val tokenTtlHours: Long = 24,
    /** Порт mTLS-листенера для агентов (реш. 616, 630); не задан — mTLS выключен (CSR игнорируется). */
    val mtlsPort: Int? = null,
)

/** CA устройств: сертификат, ключ (секрет `device-ca-key`, только у backend) и срок выпуска (реш. 616). */
data class MtlsSection(
    val caCertFile: String = "/certs/device-ca.crt",
    val caKeyFile: String = "/run/secrets/device-ca-key",
    val validityDays: Long = 90,
)

data class PollingSection(val staleAfterMs: Long = 90_000)

/** Пороги, которые проверяет бэкенд (реш. 415): R-06 — вход < [freeMbEnter], выход ≥ [freeMbExit]. */
data class AlertsSection(val freeMbEnter: Long = 500, val freeMbExit: Long = 600)

/** `desired` роли: интервал телеметрии, пороги, отслеживаемые приложения и цели проверок (ТЗ 7.2). */
data class RoleDesiredSection(
    val intervalSec: Int = 30,
    val thresholds: ThresholdsSection = ThresholdsSection(),
    val watchedApps: List<String> = emptyList(),
    val probes: List<ProbeSection> = emptyList(),
)

data class ThresholdsSection(val batteryLowPct: Int = 20, val tempHighC: Double = 45.0, val fgAbsentMin: Int = 10)

/** Цель проверки (FR-AG-30): `reference` — эталонная цель классификатора (`ref`). */
data class ProbeSection(
    val id: String,
    val url: String,
    val type: String = "http",
    val intervalSec: Int = 30,
    val timeoutMs: Long = 5_000,
    val failThreshold: Int = 3,
    val reference: Boolean = false,
    val expectedStatus: Int? = null,
)

/** Классификатор инцидентов (реш. 409–412): пороги P и M, окно, тик, цели. */
data class IncidentsSection(
    val backendDownPct: Int = 50,
    val minRestaurants: Int = 3,
    val restaurantSharePct: Int = 25,
    val offlinePct: Int = 50,
    val primaryTarget: String = "api",
    val refTarget: String = "ref",
    val windowSec: Long = 120,
    val silentAfterHours: Long = 24,
    val resolveAfterTicks: Int = 2,
    val tickMs: Long = 30_000,
)

/**
 * Сессии (реш. 417, 531): refresh живёт [refreshIdleHours] с ротации, не дольше [sessionMaxDays] со входа; повтор
 * только что ротированного токена с неиспользованным преемником прощается [reuseGraceSec].
 */
data class AuthSection(val refreshIdleHours: Long = 24, val sessionMaxDays: Long = 7, val reuseGraceSec: Long = 60)

/** Rate limit на клиента (IP); [pollAuthFailuresPerMinute] — неудачные Basic-проверки устройств на `/poll/…` (R-7). */
data class RateLimitSection(
    val loginPerMinute: Int = 10,
    val provisionPerMinute: Int = 60,
    val pollAuthFailuresPerMinute: Int = 60,
)

/** Фоновые задачи (реш. 214, контракт КМ2b): истечение команд и presence опроса — каждые 5 с. */
data class JobsSection(
    val expireCommandsMs: Long = 5_000,
    val markStalePollersMs: Long = 5_000,
    val metricsLogMs: Long = 60_000,
)

object AppConfigLoader {
    const val ENV_PREFIX = "RF_"
    const val CONFIG_FILE_ENV = "RF_CONFIG"
    private const val RESOURCE = "/application.yaml"

    @OptIn(ExperimentalHoplite::class)
    fun load(env: Map<String, String>): AppConfig = ConfigLoaderBuilder.defaultWithoutPropertySources()
        // Sealed-типов в конфиге нет; явный режим убирает предупреждение hoplite в stdout
        .withExplicitSealedTypes()
        .addPropertySource(EnvironmentVariablesPropertySource({ env - CONFIG_FILE_ENV }, ENV_PREFIX))
        .apply { env[CONFIG_FILE_ENV]?.let { addFileSource(it, optional = false) } }
        .addResourceSource(RESOURCE)
        .build()
        .loadConfigOrThrow<AppConfig>()
}
