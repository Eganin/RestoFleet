package ru.restofleet.server.app.di

import ru.restofleet.server.domain.profile.AreaRecompute
import ru.restofleet.server.api.ReportUseCases
import ru.restofleet.server.api.RuleUseCases
import ru.restofleet.server.domain.alert.usecase.MatureConditions
import ru.restofleet.server.domain.alert.usecase.EvaluateServerRules
import ru.restofleet.server.api.ProfileUseCases
import ru.restofleet.server.api.AuditUseCases
import io.github.oshai.kotlinlogging.KotlinLogging
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import ru.restofleet.server.api.AlertUseCases
import ru.restofleet.server.api.AccessUseCases
import ru.restofleet.server.api.ApiUseCases
import ru.restofleet.server.api.ApiSettings
import ru.restofleet.server.api.IncidentUseCases
import ru.restofleet.server.api.RealtimeUseCases
import ru.restofleet.server.api.ws.RealtimeHub
import ru.restofleet.server.data.realtime.SharedFlowEventBus
import ru.restofleet.server.api.AuthUseCases
import ru.restofleet.server.api.CommandUseCases
import ru.restofleet.server.api.DevicePayloadDecoder
import ru.restofleet.server.api.DeviceUseCases
import ru.restofleet.server.api.PollUseCases
import ru.restofleet.server.api.ProvisioningUseCases
import ru.restofleet.server.api.RestaurantUseCases
import ru.restofleet.server.api.ShadowUseCases
import ru.restofleet.server.api.di.apiModule
import ru.restofleet.server.app.config.JobsSection
import ru.restofleet.server.app.config.RuntimeConfig
import ru.restofleet.server.app.serve.IngestLifecycle
import ru.restofleet.server.app.serve.PeriodicJob
import ru.restofleet.server.data.di.dataModule
import ru.restofleet.server.data.di.domainModule
import ru.restofleet.server.data.ingest.IngestMetrics
import ru.restofleet.server.data.ingest.RestPayloadDecoder
import ru.restofleet.server.data.mqtt.MqttBackend
import ru.restofleet.server.domain.command.CommandReport
import ru.restofleet.server.domain.provisioning.ProvisioningSettings
import ru.restofleet.server.domain.command.usecase.ExpireCommands
import ru.restofleet.server.domain.ingest.DeviceDataBatch
import ru.restofleet.server.domain.incident.IncidentSettings
import ru.restofleet.server.domain.incident.usecase.EvaluateIncidents
import ru.restofleet.server.domain.polling.usecase.MarkStalePollers
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job

/**
 * Composition root бэкенда (план 2.4): настройки из конфигурации (с прочитанными секретами), мост порта разбора тел
 * REST-опроса на декодер `server:data` (реш. 246), адаптер ingest и периодические задачи. `domainModule` остаётся в
 * `server:data` (реш. 251).
 */
fun appModule(runtime: RuntimeConfig): Module = module {
    single { runtime.data }
    single { runtime.provisioning }
    single { runtime.polling }
    single { runtime.auth }
    single { runtime.rules }
    single { runtime.incidents }
    runtime.api?.let { api -> single { api } }
    single<DevicePayloadDecoder> { DataPayloadDecoder(get()) }
    single<IngestLifecycle> { MqttIngest(get()) }
    single { runtime.jobs }
    singleOf(::ServeJobs)
}

/**
 * Периодические задачи `serve` (контракт КМ2b): `ExpireCommands` и `MarkStalePollers` каждые 5 с, тик инцидентов
 * каждые 30 с (ПМ3), счётчики ingest в журнал раз в минуту (только при изменении). Use cases без состояния — один
 * экземпляр на всё время работы.
 */
class ServeJobs(
    expireCommands: ExpireCommands,
    markStalePollers: MarkStalePollers,
    evaluateIncidents: EvaluateIncidents,
    matureConditions: MatureConditions,
    evaluateServerRules: EvaluateServerRules,
    incidents: IncidentSettings,
    metrics: IngestMetrics,
    settings: JobsSection,
) {
    private var lastMetrics = emptyMap<String, Long>()

    val all: List<PeriodicJob> = listOf(
        PeriodicJob("expire_commands", settings.expireCommandsMs) { expireCommands() },
        PeriodicJob("mark_stale_pollers", settings.markStalePollersMs) { markStalePollers() },
        // Тик инцидентов (реш. 411): под pg_try_advisory_xact_lock, второй экземпляр тик пропускает
        PeriodicJob("evaluate_incidents", incidents.tickMillis) { evaluateIncidents() },
        // Правила (реш. 619, 656): созревание длительности и рабочих часов — 15 с; R-11, R-12 — минута
        PeriodicJob("mature_conditions", MATURE_TICK_MS) { matureConditions() },
        PeriodicJob("server_rules", SERVER_RULES_TICK_MS) { evaluateServerRules() },
        PeriodicJob("ingest_metrics", settings.metricsLogMs) {
            val snapshot = metrics.snapshot()
            if (snapshot != lastMetrics) {
                lastMetrics = snapshot
                IngestMetricsLog.log(snapshot)
            }
            0
        },
    )
}

/** Модули `serve`; для `migrate`/`seed` — без [apiModule] (JWT им не нужен). */
/**
 * Одноразовые команды (`migrate`, `seed`, `user`): брокера нет — пересчёт области не запускается (реш. 772);
 * заменяет `BackgroundAreaRecompute` из `domainModule`.
 */
private val oneShotRecomputeModule = module {
    single<AreaRecompute> { AreaRecompute { } }
}

fun serveModules(runtime: RuntimeConfig): List<Module> = listOf(appModule(runtime), dataModule, domainModule, apiModule)

fun databaseModules(runtime: RuntimeConfig): List<Module> =
    listOf(appModule(runtime), dataModule, domainModule, oneShotRecomputeModule)

/** Use cases маршрутам — параметрами (арх. разд. 8): `get()` только здесь, в composition root. */
fun apiUseCases(koin: Koin): ApiUseCases = with(koin) {
    ApiUseCases(
        access = AccessUseCases(get(), get()),
        audit = AuditUseCases(get()),
        profiles = ProfileUseCases(get(), get(), get(), get(), get()),
        rules = RuleUseCases(get(), get(), get()),
        reports = ReportUseCases(get(), get(), get(), get()),
        auth = AuthUseCases(get(), get(), get()),
        restaurants = RestaurantUseCases(get(), get(), get(), get(), get()),
        devices = DeviceUseCases(get(), get(), get(), get(), get(), get()),
        shadows = ShadowUseCases(get(), get()),
        commands = CommandUseCases(get(), get(), get(), get(), get()),
        provisioning = ProvisioningUseCases(get(), get(), get(), get<ProvisioningSettings>().mtls),
        poll = PollUseCases(get(), get(), get(), get(), get()),
        health = get(),
        alerts = AlertUseCases(get(), get(), get(), get()),
        incidents = IncidentUseCases(get(), get(), get()),
        realtime = RealtimeUseCases(
            RealtimeHub(get(), get(), get(), get<ApiSettings>().realtime) { get<SharedFlowEventBus>().dropped },
            get(),
        ),
    )
}

/** Порт api ← декодер data: те же правила, что MQTT-ingest (реш. 241, 246). */
internal class DataPayloadDecoder(private val decoder: RestPayloadDecoder) : DevicePayloadDecoder {
    override fun telemetryBatch(deviceId: DeviceId, body: String): Outcome<DeviceDataBatch, String> =
        decoder.telemetryBatch(deviceId, body)

    override fun commandReport(deviceId: DeviceId, body: String): Outcome<CommandReport, String> =
        decoder.commandReport(deviceId, body)
}

internal class MqttIngest(private val backend: MqttBackend) : IngestLifecycle {
    override fun start(scope: CoroutineScope): Job = backend.start(scope)

    override suspend fun stop() = backend.stop()
}

internal object IngestMetricsLog {
    private val log = KotlinLogging.logger("ru.restofleet.server.app.Ingest")

    fun log(snapshot: Map<String, Long>) {
        log.info { "ingest ${snapshot.entries.joinToString(" ") { "${it.key}=${it.value}" }}" }
    }
}

private const val MATURE_TICK_MS = 15_000L
private const val SERVER_RULES_TICK_MS = 60_000L
