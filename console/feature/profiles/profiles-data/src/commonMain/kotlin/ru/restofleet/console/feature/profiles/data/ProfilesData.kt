package ru.restofleet.console.feature.profiles.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.feature.profiles.domain.AppliedReport
import ru.restofleet.console.feature.profiles.domain.PendingDevice
import ru.restofleet.console.feature.profiles.domain.ProfileCodec
import ru.restofleet.console.feature.profiles.domain.ProfileLayer
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.console.feature.profiles.domain.ProfileTree
import ru.restofleet.console.feature.profiles.domain.ProfilesRepository
import ru.restofleet.console.feature.profiles.domain.RestaurantChoice
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.protocol.rest.console.AppliedReportDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.ParamProfileDto
import ru.restofleet.shared.protocol.rest.console.ParamProfilePutDto
import ru.restofleet.shared.protocol.rest.console.RestaurantDto
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue

class ProfilesApi(private val client: HttpClient) {
    suspend fun list(): Outcome<ItemsDto<ParamProfileDto>, ConsoleError> = apiCall { client.get(ConsolePaths.PARAM_PROFILES) }

    suspend fun get(ref: ProfileRef): Outcome<ParamProfileDto, ConsoleError> =
        apiCall { client.get(ConsolePaths.paramProfile(ref.scope.wire, ref.ref)) }

    suspend fun put(ref: ProfileRef, body: ParamProfilePutDto): Outcome<ParamProfileDto, ConsoleError> =
        apiCall { client.put(ConsolePaths.paramProfile(ref.scope.wire, ref.ref)) { setBody(body) } }

    suspend fun applied(ref: ProfileRef): Outcome<AppliedReportDto, ConsoleError> =
        apiCall { client.get(ConsolePaths.paramProfileApplied(ref.scope.wire, ref.ref)) }

    suspend fun restaurants(): Outcome<ItemsDto<RestaurantDto>, ConsoleError> = apiCall { client.get(ConsolePaths.RESTAURANTS) }
}

class ProfilesRepositoryImpl(private val api: ProfilesApi) : ProfilesRepository {
    override suspend fun tree(): Outcome<ProfileTree, ConsoleError> = when (val profiles = api.list()) {
        is Outcome.Failure -> profiles
        is Outcome.Success -> when (val restaurants = api.restaurants()) {
            is Outcome.Failure -> restaurants
            is Outcome.Success -> Outcome.Success(
                ProfileTree(
                    restaurants = restaurants.value.items.map { RestaurantChoice(it.id, it.name, it.code) }.sortedBy { it.name },
                    existing = profiles.value.items.mapNotNull { dto -> dto.toRef() }.toSet(),
                ),
            )
        }
    }

    /** Нет слоя на сервере (404) — это пустой слой версии 0, а не ошибка: он создаётся первым сохранением. */
    override suspend fun layer(ref: ProfileRef): Outcome<ProfileLayer, ConsoleError> = when (val result = api.get(ref)) {
        is Outcome.Success -> Outcome.Success(result.value.toDomain(ref))
        is Outcome.Failure ->
            if (result.error == ConsoleError.NotFound) Outcome.Success(ProfileLayer(ref, ShadowLayer.EMPTY, 0, null, null)) else result
    }

    override suspend fun save(ref: ProfileRef, layer: ShadowLayer, expectedVersion: Long): Outcome<ProfileLayer, ConsoleError> =
        api.put(ref, ParamProfilePutDto(ShadowJson.layerToJson(layer), expectedVersion)).map { it.toDomain(ref) }

    override suspend fun applied(ref: ProfileRef): Outcome<AppliedReport, ConsoleError> = api.applied(ref).map { dto ->
        AppliedReport(dto.applied, dto.total, dto.pending.map { PendingDevice(it.deviceId, it.name, it.reason) }, dto.errors)
    }
}

private fun ParamProfileDto.toRef(): ProfileRef? =
    ProfileScope.entries.firstOrNull { it.wire == scope }?.takeIf { it != ProfileScope.Device }?.let { ProfileRef(it, ref) }

private fun ParamProfileDto.toDomain(requested: ProfileRef) =
    ProfileLayer(requested, ShadowJson.layerFromJson(document), version, updatedAt, updatedBy)

/** JSON слоя и значений для режима «JSON» и полей `probes`, `minAppVersions` (`null` в слое — удаление ключа). */
class JsonProfileCodec : ProfileCodec {
    override fun renderLayer(layer: ShadowLayer): String = RfJson.encodeToString(JsonObject.serializer(), ShadowJson.layerToJson(layer))

    override fun parseLayer(text: String): Outcome<ShadowLayer, ConsoleError> {
        val parsed = runCatching { RfJson.parseToJsonElement(text) }.getOrNull() as? JsonObject
        return if (parsed == null) {
            Outcome.Failure(ConsoleError.InvalidInput(null, "invalid_json"))
        } else {
            Outcome.Success(ShadowJson.layerFromJson(parsed))
        }
    }

    override fun renderValue(value: ShadowValue): String = RfJson.encodeToString(JsonElement.serializer(), ShadowJson.toElement(value))

    override fun parseValue(text: String): ShadowValue? =
        runCatching { RfJson.parseToJsonElement(text) }.getOrNull()?.let(ShadowJson::fromElement)
}
