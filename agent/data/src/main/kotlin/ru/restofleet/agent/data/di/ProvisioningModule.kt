package ru.restofleet.agent.data.di

import android.os.Build
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module
import ru.restofleet.agent.data.outbox.LocalDeviceDataReset
import ru.restofleet.agent.data.mtls.AndroidKeyEntries
import ru.restofleet.agent.data.mtls.KeyEntries
import ru.restofleet.agent.data.mtls.KeystoreClientKey
import ru.restofleet.agent.data.provisioning.OkHttpProvisioningApi
import ru.restofleet.agent.data.provisioning.ProtocolQrParser
import ru.restofleet.agent.data.provisioning.QrFrameDecoder
import ru.restofleet.agent.data.provisioning.provisioningHttpClient
import ru.restofleet.agent.domain.port.CertificateApi
import ru.restofleet.agent.domain.port.ClientKeySource
import ru.restofleet.agent.domain.port.DeviceDataReset
import ru.restofleet.agent.domain.port.ProvisioningApi
import ru.restofleet.agent.domain.port.ProvisioningQrParser
import ru.restofleet.agent.domain.port.QrCodeReader
import ru.restofleet.agent.domain.usecase.GetAgentStatus
import ru.restofleet.agent.domain.usecase.GetPermissions
import ru.restofleet.agent.domain.usecase.GetRegistration
import ru.restofleet.agent.domain.usecase.Provision
import ru.restofleet.agent.domain.usecase.ProvisionFromQr
import ru.restofleet.agent.domain.usecase.RenewCertificate
import ru.restofleet.shared.protocol.dto.DeviceInfoDto

private const val MAX_NAME = 100
private const val MAX_OS_VERSION = 32
private const val MAX_AGENT_VERSION = 64

/**
 * Провижининг (план 3.5) и use cases мастера и экрана статуса (3.6); логики здесь нет. Нужны извне: `ProvisioningTrust`
 * (debug — CA стенда, release — системное доверие; `agent:app`), `CredentialStore`, `CapabilitiesSource`,
 * `DeviceInfoSource`, `Outbox`, `AgentDatabase`, `ShadowStore`/`FileShadowStore`, `ConnectionMonitor` и `ProbeStates`
 * (из [mqttModule]),
 * `AGENT_DISPATCHER`. Сведения об устройстве обрезаются до пределов контракта K2 (модель ≤ 100, ОС ≤ 32, версия ≤ 64).
 */
val provisioningModule: Module = module {
    single {
        val context = androidContext()
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        OkHttpProvisioningApi(
            // Код одноразовый: без повторов при обрыве и без редиректов (R-17)
            baseClient = provisioningHttpClient(),
            trust = get(),
            device = DeviceInfoDto(
                model = Build.MODEL.orEmpty().take(MAX_NAME),
                manufacturer = Build.MANUFACTURER.orEmpty().take(MAX_NAME),
                osVersion = Build.VERSION.RELEASE.orEmpty().take(MAX_OS_VERSION),
                apiLevel = Build.VERSION.SDK_INT,
            ),
            agentVersion = version.take(MAX_AGENT_VERSION),
            dispatcher = get(AGENT_DISPATCHER),
        )
    }
    single<ProvisioningApi> { get<OkHttpProvisioningApi>() }
    single<CertificateApi> { get<OkHttpProvisioningApi>() }
    // Клиентский ключ mTLS (ДМ11.2): AndroidKeyStore, два слота; он же — ключ TLS для MQTT-сессии
    single<KeyEntries> { AndroidKeyEntries() }
    single { KeystoreClientKey(get(), get(AGENT_DISPATCHER)) }
    single<ClientKeySource> { get<KeystoreClientKey>() }
    single { RenewCertificate(get(), get(), get(), get()) }
    // QR провижининга (ДМ11.1): разбор нагрузки и кадра камеры
    single<ProvisioningQrParser> { ProtocolQrParser() }
    single<QrCodeReader> { QrFrameDecoder() }
    single { ProvisionFromQr(get(), get()) }
    // Регистрация под другим deviceId стирает данные прежнего (R-3): Room из storageModule, тень из mqttModule
    single<DeviceDataReset> { LocalDeviceDataReset(get(), get()) }
    single { Provision(get(), get(), get(), get<ClientKeySource>()) }
    single { GetRegistration(get()) }
    single { GetPermissions(get()) }
    single { GetAgentStatus(get(), get(), get(), get(), get(), get(), get()) }
}
