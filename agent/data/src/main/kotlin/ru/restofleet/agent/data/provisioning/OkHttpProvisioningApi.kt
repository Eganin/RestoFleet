package ru.restofleet.agent.data.provisioning

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.serialization.SerializationException
import okhttp3.Credentials
import okhttp3.OkHttpClient
import ru.restofleet.agent.data.mtls.CertificateChain
import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.BrokerEndpoint
import ru.restofleet.agent.domain.model.CertificateGrant
import ru.restofleet.agent.domain.model.DeviceRole
import ru.restofleet.agent.domain.model.IssuedCertificate
import ru.restofleet.agent.domain.model.ProvisionedDevice
import ru.restofleet.agent.domain.port.CertificateApi
import ru.restofleet.agent.domain.port.ProvisioningApi
import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.dto.DeviceInfoDto
import ru.restofleet.shared.protocol.rest.CertificateDto
import ru.restofleet.shared.protocol.rest.CertificateRenewRequestDto
import ru.restofleet.shared.protocol.rest.MqttEndpointDto
import ru.restofleet.shared.protocol.rest.ProvisionRequestDto
import ru.restofleet.shared.protocol.rest.ProvisionResponseDto
import ru.restofleet.shared.protocol.rest.RestPaths

/**
 * Провижининг по REST (FR-AG-10, контракт K2): `POST {baseUrl}/api/v1/provision` с [ProvisionRequestDto] (код,
 * сведения об устройстве [device], версия агента). Ответ 201 — [ProvisionResponseDto], проверяется до сохранения:
 * `deviceId` годится в топики, роль известна, адрес брокера — имя или IP без схемы, порт 1..65535, пароль непустой.
 * Отказ бэкенда — по его `code` (реш. 247), без кода — по HTTP-статусу (502 nginx без бэкенда — `server_unavailable`).
 * Сеть: TLS — `tls_error`, таймаут — `timeout`, прочий ввод-вывод — `no_network`. Код и пароль не логируются и в
 * ошибки не попадают; повтор запроса при обрыве выключен у [baseClient] (код одноразовый).
 *
 * mTLS (ДМ11.2, реш. 616): CSR уходит в запросе; сертификат ответа разбирается (срок листового), битый сертификат или
 * адрес mTLS — как их отсутствие (регистрация по паролю). [renew] — продление по Basic устройства
 * (`POST /devices/self/certificate`), отказы — те же коды.
 */
class OkHttpProvisioningApi(
    baseClient: OkHttpClient,
    trust: ProvisioningTrust,
    private val device: DeviceInfoDto,
    private val agentVersion: String,
    dispatcher: CoroutineDispatcher,
) : ProvisioningApi, CertificateApi {
    private val http = ProvisioningHttp(baseClient, trust, dispatcher)

    override suspend fun provision(
        baseUrl: String,
        code: String,
        csrPem: String?,
    ): Outcome<ProvisionedDevice, ProvisionError> {
        val body = RfJson.encodeToString(
            ProvisionRequestDto.serializer(),
            ProvisionRequestDto(code, device, agentVersion, csrPem),
        )
        return http.call(baseUrl, RestPaths.PROVISION, body, authorization = null, ::parseSuccess)
    }

    override suspend fun renew(
        baseUrl: String,
        deviceId: DeviceId,
        password: String,
        csrPem: String,
    ): Outcome<CertificateGrant, ProvisionError> {
        val body = RfJson.encodeToString(CertificateRenewRequestDto.serializer(), CertificateRenewRequestDto(csrPem))
        val authorization = Credentials.basic(deviceId.value, password, Charsets.UTF_8)
        return http.call(baseUrl, RestPaths.SELF_CERTIFICATE, body, authorization, ::parseCertificate)
    }

    /** Битый ответ — `invalid_response`; неверный адрес листенера отбрасывается (как у провижининга, реш. 776). */
    @Suppress("SwallowedException")
    private fun parseCertificate(body: String): Outcome<CertificateGrant, ProvisionError> {
        val dto = try {
            RfJson.decodeFromString(CertificateDto.serializer(), body)
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
        val issued = dto?.let { CertificateChain.issued(it.certificate) }
        return issued?.let { Outcome.Success(CertificateGrant(it.copy(notAfter = dto.notAfter), dto.mtls?.endpoint())) }
            ?: Outcome.Failure(ProvisionError.InvalidResponse)
    }

    private fun MqttEndpointDto.endpoint(): BrokerEndpoint? =
        takeIf { HOST.matches(it.host) && it.port in PORTS }?.let { BrokerEndpoint(it.host, it.port) }

    private fun decode(body: String): ProvisionResponseDto? = try {
        RfJson.decodeFromString(ProvisionResponseDto.serializer(), body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parseSuccess(body: String): Outcome<ProvisionedDevice, ProvisionError> {
        val dto = decode(body) ?: return Outcome.Failure(ProvisionError.InvalidResponse)
        val id = DeviceId.parse(dto.deviceId)
        val role = DeviceRole.fromCode(dto.role)
        val valid = id != null && role != null && HOST.matches(dto.mqtt.host) && dto.mqtt.port in PORTS &&
            dto.password.isNotEmpty() && dto.restaurantId.isNotBlank()
        return if (valid) {
            Outcome.Success(
                ProvisionedDevice(
                    id, dto.password, dto.restaurantId, role, dto.mqtt.host, dto.mqtt.port,
                    // V-5: необязательные; пустые и слишком длинные — как отсутствующие (показ, не идентификатор)
                    dto.restaurantCode.display(MAX_CODE), dto.restaurantName.display(MAX_NAME),
                    certificate = dto.certificate?.let(CertificateChain::issued),
                    mtlsEndpoint = dto.mtls?.endpoint(),
                ),
            )
        } else {
            Outcome.Failure(ProvisionError.InvalidResponse)
        }
    }

    private fun String?.display(max: Int): String? = this?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }

    private companion object {
        /** Пределы показа кода и названия ресторана (V-5): у бэкенда 32 и 200 символов. */
        const val MAX_CODE = 32
        const val MAX_NAME = 200
        val PORTS = 1..65_535
        val HOST = Regex("^[A-Za-z0-9._:-]{1,253}$")
    }
}
