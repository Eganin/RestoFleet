package ru.restofleet.console.feature.restaurants.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.network.apiCall
import ru.restofleet.console.feature.restaurants.domain.Restaurant
import ru.restofleet.console.feature.restaurants.domain.RestaurantDraft
import ru.restofleet.console.feature.restaurants.domain.RestaurantPatch
import ru.restofleet.console.feature.restaurants.domain.RestaurantsRepository
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.kernel.map
import ru.restofleet.shared.protocol.dto.WorkHoursDto
import ru.restofleet.shared.protocol.rest.console.ConsolePaths
import ru.restofleet.shared.protocol.rest.console.CreateRestaurantRequestDto
import ru.restofleet.shared.protocol.rest.console.ItemsDto
import ru.restofleet.shared.protocol.rest.console.RestaurantDto
import ru.restofleet.shared.protocol.rest.console.UpdateRestaurantRequestDto

class RestaurantsApi(private val client: HttpClient) {
    suspend fun list(): Outcome<ItemsDto<RestaurantDto>, ConsoleError> = apiCall { client.get(ConsolePaths.RESTAURANTS) }

    suspend fun get(id: String): Outcome<RestaurantDto, ConsoleError> = apiCall { client.get(ConsolePaths.restaurant(id)) }

    suspend fun create(request: CreateRestaurantRequestDto): Outcome<RestaurantDto, ConsoleError> =
        apiCall { client.post(ConsolePaths.RESTAURANTS) { setBody(request) } }

    suspend fun update(id: String, request: UpdateRestaurantRequestDto): Outcome<RestaurantDto, ConsoleError> =
        apiCall { client.patch(ConsolePaths.restaurant(id)) { setBody(request) } }

}

class RestaurantsRepositoryImpl(private val api: RestaurantsApi) : RestaurantsRepository {
    private val changeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val changes: Flow<Unit> = changeEvents

    override suspend fun list(): Outcome<List<Restaurant>, ConsoleError> =
        api.list().map { dto -> dto.items.map { it.toDomain() }.sortedBy { it.name } }

    override suspend fun get(id: String): Outcome<Restaurant, ConsoleError> = api.get(id).map { it.toDomain() }

    override suspend fun create(draft: RestaurantDraft): Outcome<Restaurant, ConsoleError> = api.create(
        CreateRestaurantRequestDto(
            code = draft.code, name = draft.name, city = draft.city, address = draft.address, timezone = draft.timezone,
            workHours = draft.workHours?.let(WorkHoursDto::from),
        ),
    ).map { it.toDomain() }.alsoNotify()

    override suspend fun update(id: String, patch: RestaurantPatch): Outcome<Restaurant, ConsoleError> = api.update(
        id,
        UpdateRestaurantRequestDto(
            name = patch.name, city = patch.city, address = patch.address, timezone = patch.timezone,
            workHours = patch.workHours?.let(WorkHoursDto::from),
            clearWorkHours = patch.clearWorkHours.takeIf { it },
        ),
    ).map { it.toDomain() }.alsoNotify()

    private fun Outcome<Restaurant, ConsoleError>.alsoNotify(): Outcome<Restaurant, ConsoleError> {
        if (this is Outcome.Success) changeEvents.tryEmit(Unit)
        return this
    }

}

internal fun RestaurantDto.toDomain() = Restaurant(
    id = id,
    code = code,
    name = name,
    city = city,
    address = address,
    timezone = timezone,
    workHours = workHours?.toSchedule(),
    devicesOnline = devicesOnline,
    devicesTotal = devicesTotal,
)
