package ru.restofleet.server.api

import ru.restofleet.server.domain.availability.usecase.GetAvailability
import ru.restofleet.server.domain.report.usecase.BuildRestaurantsReport
import ru.restofleet.server.domain.report.usecase.BuildProblemDevicesReport
import ru.restofleet.server.domain.report.usecase.BuildBackendReport
import ru.restofleet.server.domain.rule.usecase.ListAlertRules
import ru.restofleet.server.domain.rule.usecase.SaveAlertRule
import ru.restofleet.server.domain.rule.usecase.DeleteAlertRule
import ru.restofleet.server.domain.profile.usecase.ListProfiles
import ru.restofleet.server.domain.profile.usecase.GetProfile
import ru.restofleet.server.domain.profile.usecase.UpdateProfile
import ru.restofleet.server.domain.profile.usecase.GetAppliedReport
import ru.restofleet.server.domain.profile.usecase.GetResolvedDesired
import ru.restofleet.server.domain.restaurant.usecase.GetRestaurantDeviceCounts
import ru.restofleet.server.domain.provisioning.BrokerEndpoint
import ru.restofleet.server.domain.provisioning.usecase.RenewCertificate
import ru.restofleet.server.domain.command.usecase.GetGroupCommand
import ru.restofleet.server.domain.command.usecase.SendGroupCommand
import ru.restofleet.server.domain.audit.usecase.ListAudit
import ru.restofleet.server.domain.access.usecase.CheckDeviceAccess
import ru.restofleet.server.domain.access.usecase.ResolvePrincipal
import ru.restofleet.server.domain.alert.usecase.AcknowledgeAlert
import ru.restofleet.server.domain.alert.usecase.GetSummary
import ru.restofleet.server.domain.alert.usecase.ListAlerts
import ru.restofleet.server.domain.alert.usecase.ResolveAlert
import ru.restofleet.server.domain.auth.usecase.Login
import ru.restofleet.server.domain.auth.usecase.Logout
import ru.restofleet.server.domain.auth.usecase.RefreshSession
import ru.restofleet.server.domain.command.CommandReport
import ru.restofleet.server.domain.command.usecase.GetCommand
import ru.restofleet.server.domain.command.usecase.HandleCommandResult
import ru.restofleet.server.domain.command.usecase.ListDeviceCommands
import ru.restofleet.server.domain.command.usecase.SendCommand
import ru.restofleet.server.domain.device.usecase.DecommissionDevice
import ru.restofleet.server.domain.device.usecase.GetDevice
import ru.restofleet.server.domain.device.usecase.ListDevices
import ru.restofleet.server.domain.health.usecase.CheckHealth
import ru.restofleet.server.domain.incident.usecase.AcknowledgeIncident
import ru.restofleet.server.domain.incident.usecase.GetIncident
import ru.restofleet.server.domain.incident.usecase.ListIncidents
import ru.restofleet.server.domain.ingest.DeviceDataBatch
import ru.restofleet.server.domain.ingest.usecase.GetEventHistory
import ru.restofleet.server.domain.ingest.usecase.GetProbeHistory
import ru.restofleet.server.domain.ingest.usecase.GetTelemetryHistory
import ru.restofleet.server.domain.polling.usecase.AuthenticateDevice
import ru.restofleet.server.domain.polling.usecase.PollCommands
import ru.restofleet.server.domain.polling.usecase.PollTelemetry
import ru.restofleet.server.domain.provisioning.usecase.IssueProvisioningTokens
import ru.restofleet.server.domain.provisioning.usecase.ProvisionDevice
import ru.restofleet.server.domain.restaurant.usecase.CreateRestaurant
import ru.restofleet.server.domain.restaurant.usecase.GetRestaurant
import ru.restofleet.server.domain.restaurant.usecase.ListRestaurants
import ru.restofleet.server.domain.restaurant.usecase.UpdateRestaurant
import ru.restofleet.server.domain.shadow.usecase.GetShadow
import ru.restofleet.server.domain.shadow.usecase.UpdateDesired
import ru.restofleet.server.api.ws.RealtimeHub
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome

/**
 * Всё, что нужно маршрутам: use cases приходят параметрами (арх. разд. 8), собирает их composition root
 * (`server:app`, Koin). Группы — по фичам, чтобы у функции маршрутов было немного параметров.
 */
class ApiUseCases(
    val access: AccessUseCases,
    val auth: AuthUseCases,
    val restaurants: RestaurantUseCases,
    val devices: DeviceUseCases,
    val shadows: ShadowUseCases,
    val commands: CommandUseCases,
    val provisioning: ProvisioningUseCases,
    val poll: PollUseCases,
    val health: CheckHealth,
    val alerts: AlertUseCases,
    val incidents: IncidentUseCases,
    val realtime: RealtimeUseCases,
    val audit: AuditUseCases,
    val profiles: ProfileUseCases,
    val rules: RuleUseCases,
    val reports: ReportUseCases,
)

/** Доступность и отчёты (ДМ5, реш. 657). */
class ReportUseCases(
    val availability: GetAvailability,
    val restaurants: BuildRestaurantsReport,
    val problemDevices: BuildProblemDevicesReport,
    val backend: BuildBackendReport,
)

/** Переопределения правил (реш. 619). */
class RuleUseCases(val list: ListAlertRules, val save: SaveAlertRule, val delete: DeleteAlertRule)

/** Профили параметров (реш. 618). */
class ProfileUseCases(
    val list: ListProfiles,
    val get: GetProfile,
    val update: UpdateProfile,
    val applied: GetAppliedReport,
    val resolved: GetResolvedDesired,
)

/** Журнал аудита (FR-BE-53). */
class AuditUseCases(val list: ListAudit)

/** WebSocket консоли: хаб рассылки (создаёт composition root вместе с шиной) и часы для `exp`. */
class RealtimeUseCases(val hub: RealtimeHub, val clock: Clock)

/** Доступ (реш. 612): пользователь запроса и проверка устройства в его области. */
class AccessUseCases(val resolve: ResolvePrincipal, val device: CheckDeviceAccess)

class AuthUseCases(val login: Login, val refresh: RefreshSession, val logout: Logout)

class RestaurantUseCases(
    val create: CreateRestaurant,
    val update: UpdateRestaurant,
    val get: GetRestaurant,
    val list: ListRestaurants,
    val counts: GetRestaurantDeviceCounts,
)

class DeviceUseCases(
    val list: ListDevices,
    val get: GetDevice,
    val decommission: DecommissionDevice,
    val telemetry: GetTelemetryHistory,
    val probes: GetProbeHistory,
    val events: GetEventHistory,
)

class ShadowUseCases(val get: GetShadow, val update: UpdateDesired)

class CommandUseCases(
    val send: SendCommand,
    val get: GetCommand,
    val history: ListDeviceCommands,
    val sendGroup: SendGroupCommand,
    val getGroup: GetGroupCommand,
)

class IncidentUseCases(val list: ListIncidents, val get: GetIncident, val acknowledge: AcknowledgeIncident)

class AlertUseCases(
    val list: ListAlerts,
    val acknowledge: AcknowledgeAlert,
    val resolve: ResolveAlert,
    val summary: GetSummary,
)

class ProvisioningUseCases(
    val issue: IssueProvisioningTokens,
    val provision: ProvisionDevice,
    val renewCertificate: RenewCertificate,
    /** Адрес mTLS-листенера для ответа продления (`null` — mTLS выключен; реш. 776). */
    val mtlsEndpoint: BrokerEndpoint? = null,
)

class PollUseCases(
    val authenticate: AuthenticateDevice,
    val telemetry: PollTelemetry,
    val commands: PollCommands,
    val result: HandleCommandResult,
    val decoder: DevicePayloadDecoder,
)

/**
 * Разбор тела REST-опроса устройства (FR-BE-54) — **теми же правилами**, что MQTT-ingest (реш. 241, 246). Порт
 * presentation-слоя: реализация — декодер `server:data`, подключает `server:app`. Отказ — машиночитаемая причина без
 * payload (`bad_json:…`, `bad_ts:…`, `nul_char`).
 */
interface DevicePayloadDecoder {
    fun telemetryBatch(deviceId: DeviceId, body: String): Outcome<DeviceDataBatch, String>

    fun commandReport(deviceId: DeviceId, body: String): Outcome<CommandReport, String>
}
