package ru.restofleet.server.domain.alert.usecase

import ru.restofleet.shared.kernel.DeviceId
import ru.restofleet.server.domain.alert.Alert
import ru.restofleet.server.domain.alert.AlertFilter
import ru.restofleet.server.domain.alert.AlertRepository
import ru.restofleet.server.domain.alert.AlertState
import ru.restofleet.server.domain.alert.AlertSubject
import ru.restofleet.server.domain.alert.RuleId
import ru.restofleet.server.domain.common.PageRequest
import ru.restofleet.server.domain.common.TransactionRunner
import ru.restofleet.server.domain.common.inTransaction
import ru.restofleet.server.domain.device.Device
import ru.restofleet.server.domain.device.DeviceFilter
import ru.restofleet.server.domain.device.DeviceRepository
import ru.restofleet.server.domain.ingest.DeviceAppRepository
import ru.restofleet.server.domain.profile.ParamProfileRepository
import ru.restofleet.server.domain.profile.ProfileKey
import ru.restofleet.server.domain.profile.ProfileScope
import ru.restofleet.server.domain.realtime.EventBus
import ru.restofleet.server.domain.realtime.RealtimeEvent
import ru.restofleet.server.domain.rule.AlertRuleRepository
import ru.restofleet.server.domain.rule.RuleCatalog
import ru.restofleet.server.domain.rule.RuleSettingsResolver
import ru.restofleet.server.domain.shadow.DesiredDefaults
import ru.restofleet.server.domain.shadow.DesiredKeys
import ru.restofleet.server.domain.shadow.ShadowRepository
import ru.restofleet.shared.kernel.Clock
import ru.restofleet.shared.kernel.IdGenerator
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowMerge
import ru.restofleet.shared.shadow.ShadowValue

/**
 * Серверные правила устройства (реш. 619, 656), тик раз в минуту:
 * - **R-11** — версия отслеживаемого пакета ниже `minAppVersions` итогового профиля устройства (`device_apps`);
 *   выход — обновление или снятие минимума;
 * - **R-12** — `delta` тени не пуста дольше `deltaMin` (умолчание 10 мин); выход — `delta` пуста.
 * Тревога открывается, если правило включено и тревоги субъекта ещё нет; закрывается автоматически. Профили читаются
 * целиком один раз (их десятки), итог слоёв считается в памяти. Возвращает число изменённых тревог.
 */
@Suppress("LongParameterList")
class EvaluateServerRules(
    private val devices: DeviceRepository,
    private val apps: DeviceAppRepository,
    private val shadows: ShadowRepository,
    private val profiles: ParamProfileRepository,
    private val defaults: DesiredDefaults,
    private val alerts: AlertRepository,
    private val rules: AlertRuleRepository,
    private val ids: IdGenerator,
    private val bus: EventBus,
    private val tx: TransactionRunner,
    private val clock: Clock,
) {
    suspend operator fun invoke(): Int {
        val now = clock.nowMillis()
        val changed = tx.inTransaction {
            val active = devicesById()
            val settings = RuleSettingsResolver(rules.list())
            val wanted = appViolations(active) + deltaViolations(active, settings, now)
            // Отдельно по каждому правилу и все страницы (RV-18, реш. 770): иначе свежие тревоги других правил
            // вытесняли бы R-11/R-12 из первых MAX строк
            val existing = activeOf(RuleId.R11) + activeOf(RuleId.R12)
            val fresh = wanted.filterKeys { subject -> existing.none { it.subject == subject } }
            val opened = fresh.mapNotNull { (subject, details) ->
                val device = active[subject.deviceId] ?: return@mapNotNull null
                if (!settings.resolve(subject.rule, device.restaurantId, device.role).enabled) return@mapNotNull null
                Alert(ids.newId(), subject, device.restaurantId, AlertState.OPEN, now, details = details)
                    .also { alerts.insert(it) }.id
            }
            val resolved = existing.filter { it.subject !in wanted }
                .filter { alerts.autoResolve(it.id, now) }.map { it.id }
            opened + resolved
        }
        if (changed.isNotEmpty()) {
            tx.inTransaction { alerts.views(changed) }.forEach { bus.publish(RealtimeEvent.AlertChanged(it)) }
        }
        return changed.size
    }

    private suspend fun activeOf(rule: RuleId): List<Alert> {
        val filter = AlertFilter(rule = rule, activeOnly = true, includeSuppressed = true)
        val all = mutableListOf<Alert>()
        var offset = 0L
        do {
            val page = alerts.list(filter, PageRequest.of(MAX, offset))
            all += page.map { it.alert }
            offset += page.size
        } while (page.size == MAX)
        return all
    }

    private suspend fun devicesById(): Map<DeviceId, Device> {
        val all = mutableListOf<Device>()
        var offset = 0L
        do {
            val page = devices.list(DeviceFilter(), PageRequest.of(MAX, offset))
            all += page.filterNot { it.isDecommissioned }
            offset += page.size
        } while (page.size == MAX)
        return all.associateBy { it.id }
    }

    private suspend fun appViolations(active: Map<DeviceId, Device>): Map<AlertSubject, Map<String, String>> {
        val layers = profiles.list().associate { it.key to it.layer }
        return apps.all().mapNotNull { app ->
            val device = active[app.deviceId] ?: return@mapNotNull null
            val minimum = minVersions(device, layers)[app.pkg] ?: return@mapNotNull null
            if (app.versionCode >= minimum) return@mapNotNull null
            AlertSubject(RuleId.R11, app.deviceId, app.pkg) to mapOf(
                "pkg" to app.pkg, "versionCode" to app.versionCode.toString(), "minVersionCode" to minimum.toString(),
            )
        }.toMap()
    }

    /** `minAppVersions` итога слоёв устройства (как [ru.restofleet.server.domain.profile.DesiredResolver]). */
    private fun minVersions(device: Device, layers: Map<ProfileKey, ShadowLayer>): Map<String, Long> {
        val role = layers[ProfileKey(ProfileScope.ROLE, device.role.code)] ?: ShadowLayer(defaults.forRole(device.role))
        val merged = ShadowMerge.merge(
            listOfNotNull(
                layers[ProfileKey.GLOBAL], role,
                layers[ProfileKey(ProfileScope.RESTAURANT, device.restaurantId.value)],
                layers[ProfileKey(ProfileScope.DEVICE, device.id.value)],
            ),
        )
        val versions = merged[DesiredKeys.MIN_APP_VERSIONS] as? ShadowValue.Obj ?: return emptyMap()
        return versions.fields.mapNotNull { (pkg, v) -> (v as? ShadowValue.Num)?.value?.toLong()?.let { pkg to it } }
            .toMap()
    }

    private suspend fun deltaViolations(
        active: Map<DeviceId, Device>,
        settings: RuleSettingsResolver,
        now: Long,
    ): Map<AlertSubject, Map<String, String>> = shadows.listActive().mapNotNull { shadow ->
        val device = active[shadow.deviceId] ?: return@mapNotNull null
        val minutes = settings.resolve(RuleId.R12, device.restaurantId, device.role).param(RuleCatalog.DELTA_MIN)
            ?: DEFAULT_DELTA_MIN
        val stale = !shadow.delta.isEmpty && now - shadow.desiredUpdatedAt > (minutes * MS_PER_MIN).toLong()
        if (!stale) return@mapNotNull null
        AlertSubject(RuleId.R12, shadow.deviceId) to mapOf(
            "keys" to shadow.delta.fields.keys.sorted().joinToString(","),
            "desiredVersion" to shadow.desiredVersion.toString(),
        )
    }.toMap()

    private companion object {
        const val MAX = PageRequest.MAX_LIMIT
        const val DEFAULT_DELTA_MIN = 10.0
        const val MS_PER_MIN = 60_000.0
    }
}
