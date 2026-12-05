package ru.restofleet.server.api.provisioning

import ru.restofleet.shared.protocol.rest.CertificateRenewRequestDto
import ru.restofleet.shared.protocol.rest.CertificateDto
import ru.restofleet.server.api.auth.device
import ru.restofleet.server.api.access.actor
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.restofleet.server.api.ProvisioningUseCases
import ru.restofleet.server.api.error.ApiException
import ru.restofleet.server.api.error.orThrow
import ru.restofleet.server.api.http.noStore
import ru.restofleet.server.api.http.requireText
import ru.restofleet.server.domain.device.DeviceInfo
import ru.restofleet.server.domain.device.DeviceRole
import ru.restofleet.server.domain.provisioning.IssueTokensRequest
import ru.restofleet.server.domain.provisioning.IssuedToken
import ru.restofleet.server.domain.provisioning.ProvisionRequest
import ru.restofleet.server.domain.provisioning.ProvisionedDevice
import ru.restofleet.server.domain.restaurant.RestaurantId
import ru.restofleet.shared.protocol.rest.MqttEndpointDto
import ru.restofleet.shared.protocol.rest.ProvisionRequestDto
import ru.restofleet.shared.protocol.rest.ProvisionResponseDto
import ru.restofleet.shared.protocol.rest.console.IssueTokenRequestDto
import ru.restofleet.shared.protocol.rest.console.IssueTokensBatchRequestDto
import ru.restofleet.shared.protocol.rest.console.IssuedTokenDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto

/** Выпуск кодов (admin JWT). Ответ несёт секреты — `Cache-Control: no-store`. */
fun Route.tokenRoutes(useCases: ProvisioningUseCases) {
    post("/provisioning/tokens") {
        val request = call.receive<IssueTokenRequestDto>()
        val request1 = issue(request.restaurantId, request.role, request.name, 1)
        val issued = useCases.issue(request1, call.actor()).orThrow()
        call.noStore()
        call.respond(HttpStatusCode.Created, issued.single().toDto())
    }
    post("/provisioning/tokens:batch") {
        val request = call.receive<IssueTokensBatchRequestDto>()
        val batch = issue(request.restaurantId, request.role, request.name, request.count)
        val issued = useCases.issue(batch, call.actor()).orThrow()
        call.noStore()
        call.respond(HttpStatusCode.Created, ItemsDto(issued.map { it.toDto() }))
    }
}

/**
 * Обмен кода на учётку устройства (FR-BE-02, без JWT, под rate limit): тело и ответ — REST-контракт агента
 * `shared:protocol.rest` (реш. 222). Пароль отдаётся один раз — `Cache-Control: no-store`. Ошибки кода:
 * `token_invalid` 401, `token_used` 409, `token_expired` 410 (реш. 247).
 */
fun Route.provisionRoute(useCases: ProvisioningUseCases) {
    post("/provision") {
        val request = call.receive<ProvisionRequestDto>().toDomain()
        // bcrypt пароля и запросы к брокеру — не на потоках вызовов Netty
        val provisioned = withContext(Dispatchers.Default) { useCases.provision(request) }.orThrow()
        call.noStore()
        call.respond(HttpStatusCode.Created, provisioned.toDto())
    }
}

private const val MAX_CODE = 64
private const val MAX_MODEL = 100
private const val MAX_OS = 32
private const val MAX_VERSION = 64

/** PEM PKCS#10 ключа P-256 — около 500 символов; запас на атрибуты. */
private const val MAX_CSR = 4_096
private val API_LEVEL = 1..1_000

private fun issue(restaurantId: String, role: String, name: String?, count: Int) = IssueTokensRequest(
    restaurantId = RestaurantId(requireText("restaurantId", restaurantId, MAX_CODE)),
    role = DeviceRole.fromCode(role) ?: throw ApiException.validation("role", "unknown"),
    name = name?.let { requireText("name", it, MAX_MODEL) },
    count = count,
)

private fun IssuedToken.toDto() = IssuedTokenDto(id, code, restaurantId.value, role.code, name, expiresAt)

private fun ProvisionRequestDto.toDomain(): ProvisionRequest {
    val info = deviceInfo
    if (info.apiLevel !in API_LEVEL) throw ApiException.validation("deviceInfo.apiLevel", "out_of_range")
    return ProvisionRequest(
        // Код только хэшируется (в БД не пишется): неверный любой длины — `token_invalid` от домена
        code = code,
        deviceInfo = DeviceInfo(
            model = requireText("deviceInfo.model", info.model, MAX_MODEL),
            manufacturer = requireText("deviceInfo.manufacturer", info.manufacturer, MAX_MODEL),
            osVersion = requireText("deviceInfo.osVersion", info.osVersion, MAX_OS),
            apiLevel = info.apiLevel,
        ),
        agentVersion = requireText("agentVersion", agentVersion, MAX_VERSION),
        csr = csr?.let { requireText("csr", it, MAX_CSR) },
    )
}

private fun ProvisionedDevice.toDto() = ProvisionResponseDto(
    deviceId = deviceId.value,
    password = password,
    restaurantId = restaurantId.value,
    role = role.code,
    mqtt = MqttEndpointDto(broker.host, broker.port),
    restaurantCode = restaurantCode,
    restaurantName = restaurantName,
    certificate = certificate,
    mtls = mtls?.let { MqttEndpointDto(it.host, it.port) },
)

/**
 * Продление сертификата устройства (Basic `deviceId:password`, реш. 616): новый CSR → новый сертификат; не чаще раза
 * в час (409 `renew_too_soon`), выведенному — 410. Ответ — сертификат и адрес mTLS-листенера (реш. 776; секрета нет).
 */
fun Route.certificateRoute(useCases: ProvisioningUseCases) {
    post("/devices/self/certificate") {
        val request = call.receive<CertificateRenewRequestDto>()
        val csr = requireText("csr", request.csr, MAX_CSR)
        val issued = withContext(Dispatchers.Default) { useCases.renewCertificate(call.device(), csr) }.orThrow()
        val mtls = useCases.mtlsEndpoint?.let { MqttEndpointDto(it.host, it.port) }
        call.respond(HttpStatusCode.Created, CertificateDto(issued.pemChain, issued.notAfter, mtls))
    }
}
