package ru.restofleet.console.feature.profiles.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue

/** Область профиля (реш. 618): слои глобальный ⊕ ресторан ⊕ роль ⊕ устройство; консоль правит первые три. */
enum class ProfileScope(val wire: String, val title: String) {
    Global("global", "глобальный"),
    Restaurant("restaurant", "ресторан"),
    Role("role", "роль"),
    Device("device", "устройство"),
}

/** Слой: область и ссылка (id ресторана или роль; у глобального `null`). */
data class ProfileRef(val scope: ProfileScope, val ref: String? = null) {
    val isGlobal: Boolean get() = scope == ProfileScope.Global

    companion object {
        val GLOBAL = ProfileRef(ProfileScope.Global)
    }
}

/** Слой профиля с версией; [version] 0 — слоя ещё нет (пустой, создаётся первым сохранением). */
data class ProfileLayer(
    val ref: ProfileRef,
    val layer: ShadowLayer,
    val version: Long,
    val updatedAt: Long?,
    val updatedBy: String?,
)

data class RestaurantChoice(val id: String, val name: String, val code: String)

/** Дерево «Глобальный · Рестораны · Роли»: какие слои уже заданы и какие рестораны доступны. */
data class ProfileTree(val restaurants: List<RestaurantChoice>, val existing: Set<ProfileRef>)

data class PendingDevice(val deviceId: String, val name: String?, val reason: String)

/** «Применено X из Y» (реш. 618): применено — `appliedVersion = version` и пустая `delta`. */
data class AppliedReport(val applied: Int, val total: Int, val pending: List<PendingDevice>, val errors: List<String>)

/** JSON-представление слоя и значений: порт, реализуется в `-data` (домен не знает о сериализации). */
interface ProfileCodec {
    fun renderLayer(layer: ShadowLayer): String

    fun parseLayer(text: String): Outcome<ShadowLayer, ConsoleError>

    fun renderValue(value: ShadowValue): String

    /** `null` — не JSON. */
    fun parseValue(text: String): ShadowValue?
}

interface ProfilesRepository {
    suspend fun tree(): Outcome<ProfileTree, ConsoleError>

    /** Слой по ссылке; нет слоя — пустой с версией 0. */
    suspend fun layer(ref: ProfileRef): Outcome<ProfileLayer, ConsoleError>

    /** [expectedVersion] — версия, на которой пользователь начал правку: несовпадение — [ConsoleError.Conflict]. */
    suspend fun save(ref: ProfileRef, layer: ShadowLayer, expectedVersion: Long): Outcome<ProfileLayer, ConsoleError>

    suspend fun applied(ref: ProfileRef): Outcome<AppliedReport, ConsoleError>
}

class LoadProfileTree(private val repository: ProfilesRepository) {
    suspend operator fun invoke(): Outcome<ProfileTree, ConsoleError> = repository.tree()
}

/** Слой для правки и нижние слои, по которым видно, откуда берётся значение (для ресторана и роли нижний — глобальный). */
data class ProfileEditorData(val current: ProfileLayer, val lower: List<ProfileLayer>)

class LoadProfileEditor(private val repository: ProfilesRepository) {
    suspend operator fun invoke(ref: ProfileRef): Outcome<ProfileEditorData, ConsoleError> =
        when (val current = repository.layer(ref)) {
            is Outcome.Failure -> current
            is Outcome.Success -> if (ref.isGlobal) {
                Outcome.Success(ProfileEditorData(current.value, emptyList()))
            } else {
                when (val global = repository.layer(ProfileRef.GLOBAL)) {
                    is Outcome.Failure -> global
                    is Outcome.Success -> Outcome.Success(ProfileEditorData(current.value, listOf(global.value)))
                }
            }
        }
}

class LoadApplied(private val repository: ProfilesRepository) {
    suspend operator fun invoke(ref: ProfileRef): Outcome<AppliedReport, ConsoleError> = repository.applied(ref)
}

/** Роли устройств, для которых задаются профили. */
enum class ProfileRoles(val wire: String, val title: String) {
    Kitchen("kitchen", "Кухня"),
    Hall("hall", "Зал"),
    Assembly("assembly", "Сборка"),
    ;

    companion object {
        val ALL: List<ProfileRoles> = entries
    }
}
