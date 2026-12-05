package ru.restofleet.server.data.di

import ru.restofleet.server.domain.profile.AreaRecompute
import ru.restofleet.server.domain.profile.BackgroundAreaRecompute
import ru.restofleet.server.data.jobs.CoroutineBackgroundJobs
import ru.restofleet.server.domain.common.BackgroundJobs
import ru.restofleet.server.domain.profile.DesiredRecompute
import ru.restofleet.server.domain.availability.usecase.GetAvailability
import ru.restofleet.server.domain.report.usecase.BuildRestaurantsReport
import ru.restofleet.server.domain.report.usecase.BuildProblemDevicesReport
import ru.restofleet.server.domain.report.usecase.BuildBackendReport
import ru.restofleet.server.data.db.ExposedAvailabilityRepository
import ru.restofleet.server.data.db.ExposedReportRepository
import ru.restofleet.server.domain.availability.AvailabilityRepository
import ru.restofleet.server.domain.report.ReportRepository
import ru.restofleet.server.data.db.ExposedAlertRuleRepository
import ru.restofleet.server.data.db.ExposedDeviceAppRepository
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.ingest.DeviceAppRepository
import ru.restofleet.server.domain.rule.AlertRuleValidator
import ru.restofleet.server.domain.rule.usecase.ListAlertRules
import ru.restofleet.server.domain.rule.usecase.SaveAlertRule
import ru.restofleet.server.domain.rule.usecase.DeleteAlertRule
import ru.restofleet.server.domain.alert.usecase.MatureConditions
import ru.restofleet.server.domain.alert.usecase.EvaluateServerRules
import ru.restofleet.server.domain.shadow.DesiredDefaults
import ru.restofleet.server.data.db.ExposedParamProfileRepository
import ru.restofleet.server.domain.profile.DesiredResolver
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileArea
import ru.restofleet.server.domain.profile.usecase.ListProfiles
import ru.restofleet.server.domain.profile.usecase.GetProfile
import ru.restofleet.server.domain.profile.usecase.UpdateProfile
import ru.restofleet.server.domain.profile.usecase.GetAppliedReport
import ru.restofleet.server.domain.profile.usecase.GetResolvedDesired
import ru.restofleet.server.domain.profile.usecase.EnsureDefaultProfiles
import ru.restofleet.server.domain.restaurant.usecase.GetRestaurantDeviceCounts
import ru.restofleet.server.domain.provisioning.ProvisioningSettings
import ru.restofleet.server.domain.provisioning.usecase.SyncBrokerAccounts
import ru.restofleet.server.domain.provisioning.usecase.RenewCertificate
import ru.restofleet.server.domain.provisioning.DeviceCertificateRepository
import ru.restofleet.server.domain.provisioning.CertificateAuthority
import ru.restofleet.server.data.db.ExposedDeviceCertificateRepository
import ru.restofleet.server.data.security.DisabledCertificateAuthority
import ru.restofleet.server.data.security.BouncyCastleCertificateAuthority
import ru.restofleet.server.domain.command.usecase.GetGroupCommand
import ru.restofleet.server.domain.command.usecase.SendGroupCommand
import ru.restofleet.server.domain.command.CommandConfirmations
import ru.restofleet.server.domain.command.ConfirmationRepository
import ru.restofleet.server.domain.command.GroupCommandRepository
import ru.restofleet.server.data.db.ExposedConfirmationRepository
import ru.restofleet.server.data.db.ExposedGroupCommandRepository
import ru.restofleet.server.data.db.ExposedAuditRepository
import ru.restofleet.server.domain.audit.AuditRepository
import ru.restofleet.server.domain.audit.AuditTrail
import ru.restofleet.server.domain.audit.usecase.ListAudit
import com.zaxxer.hikari.HikariDataSource
import org.koin.core.module.dsl.bind
import org.koin.core.module.dsl.factoryOf
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.module
import org.koin.dsl.onClose
import ru.restofleet.server.data.config.DataConfig
import ru.restofleet.server.data.db.DataSources
import ru.restofleet.server.data.db.ExposedAlertConditionRepository
import ru.restofleet.server.data.db.ExposedAlertRepository
import ru.restofleet.server.data.db.ExposedCommandRepository
import ru.restofleet.server.data.db.ExposedCredentialRepository
import ru.restofleet.server.data.db.ExposedDatabase
import ru.restofleet.server.data.db.ExposedDeviceRepository
import ru.restofleet.server.data.db.ExposedFleetQueries
import ru.restofleet.server.data.db.ExposedIncidentRepository
import ru.restofleet.server.data.db.ExposedProbeHistoryRepository
import ru.restofleet.server.data.db.PostgresJobLock
import ru.restofleet.server.data.db.ExposedProbeStateRepository
import ru.restofleet.server.data.db.ExposedRefreshTokenRepository
import ru.restofleet.server.data.db.ExposedRestaurantRepository
import ru.restofleet.server.data.db.ExposedSessionRepository
import ru.restofleet.server.data.db.ExposedShadowRepository
import ru.restofleet.server.data.db.ExposedTelemetryRepository
import ru.restofleet.server.data.db.ExposedTokenRepository
import ru.restofleet.server.data.db.ExposedTransactionRunner
import ru.restofleet.server.data.db.ExposedUserRepository
import ru.restofleet.server.data.db.ExposedUserRestaurantRepository
import ru.restofleet.server.domain.access.UserRestaurantRepository
import ru.restofleet.server.domain.access.usecase.CheckDeviceAccess
import ru.restofleet.server.domain.access.usecase.ResolvePrincipal
import ru.restofleet.server.data.health.BrokerHealthProbe
import ru.restofleet.server.data.health.DatabaseHealthProbe
import ru.restofleet.server.data.ingest.DeviceMessageDecoder
import ru.restofleet.server.data.ingest.InboundProcessor
import ru.restofleet.server.data.ingest.IngestMetrics
import ru.restofleet.server.data.ingest.IngestPipeline
import ru.restofleet.server.data.ingest.IngestProcessor
import ru.restofleet.server.data.ingest.RestPayloadDecoder
import ru.restofleet.server.data.mqtt.DynSecBrokerAccounts
import ru.restofleet.server.data.mqtt.HiveMqClient
import ru.restofleet.server.data.mqtt.HiveMqPublisher
import ru.restofleet.server.data.mqtt.MqttBackend
import ru.restofleet.server.data.mqtt.MqttTls
import ru.restofleet.server.data.realtime.SharedFlowEventBus
import ru.restofleet.server.data.security.BcryptHasher
import ru.restofleet.server.data.security.InMemoryDeviceCredentialCache
import ru.restofleet.server.data.security.SecureRandomSecrets
import ru.restofleet.server.data.security.Sha256Digest
import ru.restofleet.server.domain.alert.AlertConditionRepository
import ru.restofleet.server.domain.alert.AlertProcessor
import ru.restofleet.server.domain.alert.AlertRepository
import ru.restofleet.server.domain.alert.usecase.AcknowledgeAlert
import ru.restofleet.server.domain.alert.usecase.GetSummary
import ru.restofleet.server.domain.alert.usecase.ListAlerts
import ru.restofleet.server.domain.alert.usecase.ResolveAlert
import ru.restofleet.server.domain.auth.RefreshTokenRepository
import ru.restofleet.server.domain.auth.SessionIssuer
import ru.restofleet.server.domain.auth.UserRepository
import ru.restofleet.server.domain.auth.usecase.Login
import ru.restofleet.server.domain.auth.usecase.Logout
import ru.restofleet.server.domain.auth.usecase.RefreshSession
import ru.restofleet.server.domain.auth.usecase.DisableUser
import ru.restofleet.server.domain.auth.usecase.UpsertUser
import ru.restofleet.server.domain.command.CommandRepository
import ru.restofleet.server.domain.command.usecase.ExpireCommands
import ru.restofleet.server.domain.command.usecase.GetCommand
import ru.restofleet.server.domain.command.usecase.HandleCommandResult
import ru.restofleet.server.domain.command.usecase.ListDeviceCommands
import ru.restofleet.server.domain.command.usecase.SendCommand
import ru.restofleet.server.domain.common.PasswordHasher
import ru.restofleet.server.domain.common.SecretDigest
import ru.restofleet.server.domain.common.SecretGenerator
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.device.BrokerAccounts
import ru.restofleet.server.domain.device.CredentialRepository
import ru.restofleet.server.domain.device.DeviceCredentialCache
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.device.FleetQueries
import ru.restofleet.server.domain.device.MessagePublisher
import ru.restofleet.server.domain.device.usecase.DecommissionDevice
import ru.restofleet.server.domain.device.usecase.GetDevice
import ru.restofleet.server.domain.device.usecase.ListDevices
import ru.restofleet.server.domain.health.usecase.CheckHealth
import ru.restofleet.server.domain.incident.IncidentRepository
import ru.restofleet.server.domain.incident.IncidentSettings
import ru.restofleet.server.domain.incident.JobLock
import ru.restofleet.server.domain.incident.ProbeHistoryRepository
import ru.restofleet.server.domain.incident.ProbeStateRepository
import ru.restofleet.server.domain.incident.usecase.AcknowledgeIncident
import ru.restofleet.server.domain.incident.usecase.EvaluateIncidents
import ru.restofleet.server.domain.incident.usecase.GetIncident
import ru.restofleet.server.domain.incident.usecase.ListIncidents
import ru.restofleet.server.domain.ingest.TelemetryRepository
import ru.restofleet.server.domain.ingest.usecase.GetEventHistory
import ru.restofleet.server.domain.ingest.usecase.GetProbeHistory
import ru.restofleet.server.domain.ingest.usecase.GetTelemetryHistory
import ru.restofleet.server.domain.ingest.usecase.IngestBatch
import ru.restofleet.server.domain.polling.usecase.AuthenticateDevice
import ru.restofleet.server.domain.polling.usecase.MarkStalePollers
import ru.restofleet.server.domain.polling.usecase.PollCommands
import ru.restofleet.server.domain.polling.usecase.PollTelemetry
import ru.restofleet.server.domain.presence.SessionRepository
import ru.restofleet.server.domain.presence.usecase.HandleStatus
import ru.restofleet.server.domain.provisioning.TokenRepository
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.provisioning.usecase.IssueProvisioningTokens
import ru.restofleet.server.domain.provisioning.usecase.ProvisionDevice
import ru.restofleet.server.domain.restaurant.RestaurantRepository
import ru.restofleet.server.domain.restaurant.usecase.CreateRestaurant
import ru.restofleet.server.domain.restaurant.usecase.GetRestaurant
import ru.restofleet.server.domain.restaurant.usecase.ListRestaurants
import ru.restofleet.server.domain.restaurant.usecase.UpdateRestaurant
import ru.restofleet.server.domain.restaurant.usecase.UpsertRestaurantByCode
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.server.domain.shadow.usecase.GetShadow
import ru.restofleet.server.domain.shadow.usecase.HandleReported
import ru.restofleet.server.domain.shadow.usecase.UpdateDesired
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.kernel.SystemClock
import ru.restofleet.shared.kernel.UuidIdGenerator
import javax.sql.DataSource

/**
 * Use cases `server:domain` (один экземпляр на вызов). Domain не знает Koin (правило Konsist), поэтому модуль живёт
 * здесь, в пакете `di` (composition root). Требует бины [dataModule] и из `server:app`: `ProvisioningSettings`,
 * `PollingSettings`, `AuthSettings`, `AccessTokenIssuer`, `RuleParams`, `IncidentSettings`.
 */
val domainModule = module {
    factoryOf(::CreateRestaurant)
    factoryOf(::UpdateRestaurant)
    factoryOf(::GetRestaurant)
    factoryOf(::ListRestaurants)
    factoryOf(::UpsertRestaurantByCode)
    factoryOf(::ListDevices)
    factoryOf(::GetDevice)
    factoryOf(::DecommissionDevice)
    factoryOf(::IssueProvisioningTokens)
    factoryOf(::ProvisionDevice)
    factoryOf(::IngestBatch)
    factoryOf(::GetTelemetryHistory)
    factoryOf(::GetProbeHistory)
    factoryOf(::GetEventHistory)
    factoryOf(::HandleStatus)
    factoryOf(::UpdateDesired)
    factoryOf(::HandleReported)
    factoryOf(::GetShadow)
    factoryOf(::SendCommand)
    factoryOf(::HandleCommandResult)
    factoryOf(::ExpireCommands)
    factoryOf(::GetCommand)
    factoryOf(::AuthenticateDevice)
    factoryOf(::PollTelemetry)
    factoryOf(::PollCommands)
    factoryOf(::MarkStalePollers)
    factoryOf(::Login)
    factoryOf(::RefreshSession)
    factoryOf(::Logout)
    factoryOf(::UpsertUser)
    factoryOf(::DisableUser)
    // Кэш ресторанов наблюдателя на 30 с — один на процесс (реш. 612)
    singleOf(::ResolvePrincipal)
    factoryOf(::CheckDeviceAccess)
    singleOf(::AuditTrail)
    factoryOf(::ListAudit)
    factoryOf(::CommandConfirmations)
    factoryOf(::SendGroupCommand)
    factoryOf(::GetGroupCommand)
    factoryOf(::RenewCertificate)
    factoryOf(::SyncBrokerAccounts)
    // Профили параметров (ДМ4, реш. 618)
    single<DesiredDefaults> { get<ProvisioningSettings>().desired }
    factoryOf(::DesiredResolver)
    factoryOf(::ProfileArea)
    single { DesiredRecompute(get(), get(), get(), get(), get(), get(), get()) }
    // serve: пересчёт области в фоне; одноразовые команды подменяют на пустой (server:app, реш. 772)
    single<AreaRecompute> { BackgroundAreaRecompute(get(), get()) }
    factoryOf(::ListProfiles)
    factoryOf(::GetProfile)
    factoryOf(::UpdateProfile)
    factoryOf(::GetAppliedReport)
    factoryOf(::GetResolvedDesired)
    factoryOf(::EnsureDefaultProfiles)
    factoryOf(::GetRestaurantDeviceCounts)
    // Правила (ДМ4, реш. 619, 656)
    factoryOf(::AlertRuleValidator)
    factoryOf(::ListAlertRules)
    factoryOf(::SaveAlertRule)
    factoryOf(::DeleteAlertRule)
    factoryOf(::MatureConditions)
    factoryOf(::EvaluateServerRules)
    // Доступность и отчёты (ДМ5, реш. 657)
    factoryOf(::GetAvailability)
    factoryOf(::BuildRestaurantsReport)
    factoryOf(::BuildProblemDevicesReport)
    factoryOf(::BuildBackendReport)
    singleOf(::SessionIssuer)
    factoryOf(::AlertProcessor)
    factoryOf(::ListAlerts)
    factoryOf(::AcknowledgeAlert)
    factoryOf(::ResolveAlert)
    factoryOf(::GetSummary)
    factoryOf(::ListDeviceCommands)
    factoryOf(::EvaluateIncidents)
    factoryOf(::ListIncidents)
    factoryOf(::GetIncident)
    factoryOf(::AcknowledgeIncident)
}

/**
 * Реализации портов на PostgreSQL (Exposed, Hikari) и Mosquitto (HiveMQ), конвейер ingest. Требует бин [DataConfig]
 * из `server:app`. Пул закрывается при остановке Koin; MQTT запускает и останавливает `server:app` через
 * [MqttBackend].
 */
val dataModule = module {
    single<Clock> { SystemClock }
    single<IdGenerator> { UuidIdGenerator() }

    single { DataSources.hikari(get<DataConfig>().database) } onClose { it?.close() }
    single<DataSource> { get<HikariDataSource>() }
    single { ExposedDatabase.connect(get<DataSource>()) }
    single<TransactionRunner> { ExposedTransactionRunner(get()) }

    singleOf(::ExposedRestaurantRepository) { bind<RestaurantRepository>() }
    singleOf(::ExposedDeviceRepository) { bind<DeviceRepository>() }
    singleOf(::ExposedFleetQueries) { bind<FleetQueries>() }
    singleOf(::ExposedCredentialRepository) { bind<CredentialRepository>() }
    singleOf(::ExposedTokenRepository) { bind<TokenRepository>() }
    singleOf(::ExposedSessionRepository) { bind<SessionRepository>() }
    singleOf(::ExposedShadowRepository) { bind<ShadowRepository>() }
    singleOf(::ExposedTelemetryRepository) { bind<TelemetryRepository>() }
    singleOf(::ExposedCommandRepository) { bind<CommandRepository>() }
    singleOf(::ExposedUserRepository) { bind<UserRepository>() }
    singleOf(::ExposedUserRestaurantRepository) { bind<UserRestaurantRepository>() }
    singleOf(::ExposedAuditRepository) { bind<AuditRepository>() }
    singleOf(::ExposedGroupCommandRepository) { bind<GroupCommandRepository>() }
    singleOf(::ExposedConfirmationRepository) { bind<ConfirmationRepository>() }
    singleOf(::ExposedDeviceCertificateRepository) { bind<DeviceCertificateRepository>() }
    singleOf(::ExposedParamProfileRepository) { bind<ParamProfileRepository>() }
    singleOf(::ExposedAlertRuleRepository) { bind<AlertRuleRepository>() }
    singleOf(::ExposedDeviceAppRepository) { bind<DeviceAppRepository>() }
    singleOf(::ExposedAvailabilityRepository) { bind<AvailabilityRepository>() }
    singleOf(::ExposedReportRepository) { bind<ReportRepository>() }
    singleOf(::ExposedRefreshTokenRepository) { bind<RefreshTokenRepository>() }
    singleOf(::ExposedAlertRepository) { bind<AlertRepository>() }
    singleOf(::ExposedAlertConditionRepository) { bind<AlertConditionRepository>() }
    singleOf(::ExposedProbeStateRepository) { bind<ProbeStateRepository>() }
    singleOf(::ExposedIncidentRepository) { bind<IncidentRepository>() }
    single<ProbeHistoryRepository> { ExposedProbeHistoryRepository(get<IncidentSettings>().classifier.refTarget) }
    single<JobLock> { PostgresJobLock() }
    single { SharedFlowEventBus() }
    single<BackgroundJobs> { CoroutineBackgroundJobs() } onClose { (it as? AutoCloseable)?.close() }
    single<EventBus> { get<SharedFlowEventBus>() }

    single<PasswordHasher> { BcryptHasher() }
    single<SecretGenerator> { SecureRandomSecrets() }
    single<SecretDigest> { Sha256Digest }
    single<DeviceCredentialCache> { InMemoryDeviceCredentialCache(get(), get<DataConfig>().deviceAuthCacheTtlMs) }

    single { get<DataConfig>().mqtt.let { HiveMqClient(it, it.caFile?.let(MqttTls::trustOnly)) } }
    single<MessagePublisher> { HiveMqPublisher(get(), get()) }
    single<BrokerAccounts> { DynSecBrokerAccounts(get(), get<DataConfig>().mqtt.requestTimeoutMs) }
    // CA устройств (реш. 616): без конфигурации — заглушка, ProvisionDevice её не зовёт (mTLS выключен)
    single<CertificateAuthority> {
        get<DataConfig>().deviceCa
            ?.let { BouncyCastleCertificateAuthority.fromPem(it.certificatePem, it.keyPem, it.validityDays) }
            ?: DisabledCertificateAuthority
    }
    singleOf(::IngestMetrics)
    single { DeviceMessageDecoder(get<DataConfig>().ingest.maxPayloadBytes) }
    singleOf(::RestPayloadDecoder)
    single<InboundProcessor> { IngestProcessor(get(), get(), get(), get(), get(), get()) }
    single { IngestPipeline(get(), get<DataConfig>().ingest, get()) }
    single { MqttBackend(get(), get()) }

    single { DatabaseHealthProbe(get()) }
    single { BrokerHealthProbe(get()) }
    factory { CheckHealth(listOf(get<DatabaseHealthProbe>(), get<BrokerHealthProbe>())) }
}
