package ru.restofleet.console.feature.profiles.domain

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.shadow.DesiredErrors
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowMerge
import ru.restofleet.shared.shadow.ShadowValue
import ru.restofleet.shared.shadow.isValidPackageName
import ru.restofleet.shared.shadow.validateDesired

/** Вид значения поля: как оно вводится и разбирается. */
enum class FieldKind { Number, Text, Bool, StringList, Json }

/** Поле профиля, редактируемое формой (разд. 4.3 этапа): [path] — путь в документе, [range] — границы числа. */
data class ProfileField(
    val path: List<String>,
    val kind: FieldKind,
    val title: String,
    val range: ClosedFloatingPointRange<Double>? = null,
) {
    val key: String get() = path.joinToString(".")
}

object ProfileFields {
    const val INTERVAL = "telemetry.intervalSec"
    const val BATTERY = "thresholds.batteryLowPct"
    const val TEMP = "thresholds.tempHighC"
    const val FG_ABSENT = "thresholds.fgAbsentMin"
    const val WATCHED_APPS = "watchedApps"
    const val PROBES = "probes"
    const val MIN_APP_VERSIONS = "minAppVersions"
    const val KIOSK_ENABLED = "kiosk.enabled"
    const val KIOSK_PKG = "kiosk.pkg"
    const val KIOSK_URL = "kiosk.url"
    const val ALLOWED_APPS = "allowedApps"

    val ALL: List<ProfileField> = listOf(
        ProfileField(listOf("telemetry", "intervalSec"), FieldKind.Number, "Интервал телеметрии, с", 10.0..3_600.0),
        ProfileField(listOf("thresholds", "batteryLowPct"), FieldKind.Number, "Порог заряда, %", 1.0..99.0),
        ProfileField(listOf("thresholds", "tempHighC"), FieldKind.Number, "Порог температуры, °C", 30.0..90.0),
        ProfileField(listOf("thresholds", "fgAbsentMin"), FieldKind.Number, "Приложение не на экране, мин", 1.0..180.0),
        ProfileField(listOf("watchedApps"), FieldKind.StringList, "Отслеживаемые приложения"),
        ProfileField(listOf("probes"), FieldKind.Json, "Цели проверок (JSON)"),
        ProfileField(listOf("minAppVersions"), FieldKind.Json, "Минимальные версии приложений (JSON)"),
        ProfileField(listOf("kiosk", "enabled"), FieldKind.Bool, "Киоск включён"),
        ProfileField(listOf("kiosk", "pkg"), FieldKind.Text, "Киоск: пакет"),
        ProfileField(listOf("kiosk", "url"), FieldKind.Text, "Киоск: адрес"),
        ProfileField(listOf("allowedApps"), FieldKind.StringList, "Разрешённые приложения"),
    )

    fun byKey(key: String): ProfileField? = ALL.firstOrNull { it.key == key }
}

object ProfileErrors {
    const val NOT_A_NUMBER = "not_a_number"
    const val OUT_OF_RANGE = "out_of_range"
    const val INVALID_PACKAGE = "invalid_package"
    const val INVALID_JSON = "invalid_json"
    const val NOT_A_BOOLEAN = "not_a_boolean"
    const val PROBE = "invalid_probe"
    const val KIOSK_PKG_REQUIRED = "kiosk_package_required"
}

/** Состояние поля в редакторе: [setHere] — задано в этом слое, [removed] — слой удаляет ключ нижнего, [text] — ввод. */
data class FieldEdit(val setHere: Boolean = false, val removed: Boolean = false, val text: String = "")

/** Редактируемое состояние слоя: поля каталога плюс всё остальное, что форма не знает ([rest]) и не должна терять. */
data class ProfileEdit(val fields: Map<String, FieldEdit>, val rest: ShadowLayer)

/** Источник значения поля: слой, который его задал. */
data class FieldView(
    val field: ProfileField,
    val effective: String?,
    val source: ProfileScope?,
    val inherited: String?,
    val inheritedFrom: ProfileScope?,
)

/**
 * Редактор слоя профиля: чистые функции «слой ↔ форма», проверка итогового документа и видимые значения с источником.
 * Проверка перед `PUT` (реш. 618, 8.2): `ShadowMerge.merge` нижних слоёв и правки + `validateDesired` + границы чисел.
 */
class ProfileEditor(private val codec: ProfileCodec) {
    fun open(layer: ShadowLayer): ProfileEdit {
        val fields = ProfileFields.ALL.associate { f ->
            val value = valueAt(layer.document, f.path)
            val removed = layer.removed.any { f.path.take(it.size) == it }
            f.key to FieldEdit(setHere = value != null, removed = removed && value == null, text = value?.let { render(f, it) }.orEmpty())
        }
        return ProfileEdit(fields, rest = stripCatalog(layer))
    }

    /** Слой из формы; ошибки разбора — по ключам полей. */
    fun toLayer(edit: ProfileEdit): Outcome<ShadowLayer, Map<String, String>> {
        val errors = linkedMapOf<String, String>()
        var document = edit.rest.document
        val removed = edit.rest.removed.toMutableSet()
        ProfileFields.ALL.forEach { f ->
            val e = edit.fields[f.key] ?: return@forEach
            when {
                e.setHere -> when (val parsed = parse(f, e.text)) {
                    is Outcome.Success -> document = put(document, f.path, parsed.value)
                    is Outcome.Failure -> errors[f.key] = parsed.error
                }
                e.removed -> removed += listOf(f.path)
            }
        }
        return if (errors.isEmpty()) Outcome.Success(ShadowLayer(document, removed)) else Outcome.Failure(errors)
    }

    /** Слой как JSON для режима «JSON» и обратно. */
    fun render(layer: ShadowLayer): String = codec.renderLayer(layer)

    fun parse(text: String): Outcome<ShadowLayer, ConsoleError> = codec.parseLayer(text)

    fun merged(lower: List<ShadowLayer>, layer: ShadowLayer): ShadowDocument = ShadowMerge.merge(lower + layer)

    /** Ошибки итогового документа по ключам полей (пусто — можно сохранять). */
    fun validate(lower: List<ShadowLayer>, layer: ShadowLayer): Map<String, String> {
        val doc = merged(lower, layer)
        val errors = linkedMapOf<String, String>()
        ProfileFields.ALL.filter { it.kind == FieldKind.Number }.forEach { f ->
            val v = (valueAt(doc, f.path) as? ShadowValue.Num)?.value
            if (v != null && f.range != null && v !in f.range) errors[f.key] = ProfileErrors.OUT_OF_RANGE
        }
        val probes = (doc["probes"] as? ShadowValue.List)?.items.orEmpty().map { it as? ShadowValue.Obj }
        val interval = (valueAt(doc, listOf("telemetry", "intervalSec")) as? ShadowValue.Num)?.value?.toInt()
        val validation = validateDesired(
            telemetryIntervalSec = interval ?: DEFAULT_INTERVAL,
            watchedApps = strings(doc["watchedApps"]),
            probes = probes,
            probeId = { text(it, "id") },
            probeUrl = { text(it, "url") },
            probeType = { text(it, "type").ifEmpty { "http" } },
        )
        if (interval != null && DesiredErrors.INTERVAL_OUT_OF_RANGE in validation.errors) {
            errors.putIfAbsent(ProfileFields.INTERVAL, ProfileErrors.OUT_OF_RANGE)
        }
        if (validation.errors.any { it.startsWith("watchedApps:") }) errors[ProfileFields.WATCHED_APPS] = ProfileErrors.INVALID_PACKAGE
        if (strings(doc["allowedApps"]).any { !isValidPackageName(it) }) errors[ProfileFields.ALLOWED_APPS] = ProfileErrors.INVALID_PACKAGE
        val badProbes = validation.errors.any { it.startsWith("probes:") } || probes.any { it == null }
        if (badProbes) errors[ProfileFields.PROBES] = ProfileErrors.PROBE
        val kioskOn = (valueAt(doc, listOf("kiosk", "enabled")) as? ShadowValue.Bool)?.value == true
        val kioskPkg = (valueAt(doc, listOf("kiosk", "pkg")) as? ShadowValue.Str)?.value.orEmpty()
        if (kioskOn && !isValidPackageName(kioskPkg)) errors[ProfileFields.KIOSK_PKG] = ProfileErrors.KIOSK_PKG_REQUIRED
        return errors
    }

    /**
     * Видимые значения каталога для слоя [layer] поверх [lower] (нижние слои — от самого нижнего): итог, слой-источник,
     * значение, которое слой получил бы от нижних, и откуда оно.
     */
    fun views(lower: List<ProfileLayer>, current: ProfileLayer, layer: ShadowLayer = current.layer): List<FieldView> =
        ProfileFields.ALL.map { f ->
            val lowerDoc = ShadowMerge.merge(lower.map { it.layer })
            val inherited = valueAt(lowerDoc, f.path)
            val inheritedFrom = lower.lastOrNull { l -> valueAt(l.layer.document, f.path) != null }?.ref?.scope
            val own = valueAt(layer.document, f.path)
            val removedHere = layer.removed.any { f.path.take(it.size) == it }
            val effective = ShadowMerge.merge(lower.map { it.layer } + layer).let { valueAt(it, f.path) }
            FieldView(
                field = f,
                effective = effective?.let { render(f, it) },
                source = when {
                    own != null -> current.ref.scope
                    removedHere -> null
                    else -> inheritedFrom
                },
                inherited = inherited?.let { render(f, it) },
                inheritedFrom = inheritedFrom,
            )
        }

    private fun render(f: ProfileField, value: ShadowValue): String = when (f.kind) {
        FieldKind.Number -> (value as? ShadowValue.Num)?.value?.let(::number).orEmpty()
        FieldKind.Text -> (value as? ShadowValue.Str)?.value.orEmpty()
        FieldKind.Bool -> (value as? ShadowValue.Bool)?.value?.toString().orEmpty()
        FieldKind.StringList -> strings(value).joinToString("\n")
        FieldKind.Json -> codec.renderValue(value)
    }

    private fun parse(f: ProfileField, text: String): Outcome<ShadowValue, String> = when (f.kind) {
        FieldKind.Number -> text.trim().toDoubleOrNull()?.let { Outcome.Success(ShadowValue.Num(it)) }
            ?: Outcome.Failure(ProfileErrors.NOT_A_NUMBER)
        FieldKind.Text -> Outcome.Success(ShadowValue.Str(text.trim()))
        FieldKind.Bool -> when (text.trim().lowercase()) {
            "true" -> Outcome.Success(ShadowValue.Bool(true))
            "false" -> Outcome.Success(ShadowValue.Bool(false))
            else -> Outcome.Failure(ProfileErrors.NOT_A_BOOLEAN)
        }
        FieldKind.StringList -> Outcome.Success(
            ShadowValue.List(text.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { ShadowValue.Str(it) }),
        )
        FieldKind.Json -> codec.parseValue(text)?.let { Outcome.Success(it) } ?: Outcome.Failure(ProfileErrors.INVALID_JSON)
    }

    private fun number(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    private fun strings(value: ShadowValue?): List<String> =
        (value as? ShadowValue.List)?.items.orEmpty().mapNotNull { (it as? ShadowValue.Str)?.value }

    private fun text(obj: ShadowValue.Obj?, key: String): String = (obj?.fields?.get(key) as? ShadowValue.Str)?.value.orEmpty()

    private fun valueAt(doc: ShadowDocument, path: List<String>): ShadowValue? {
        var current: ShadowValue? = doc[path.first()]
        for (key in path.drop(1)) current = (current as? ShadowValue.Obj)?.fields?.get(key)
        return current
    }

    private fun put(doc: ShadowDocument, path: List<String>, value: ShadowValue): ShadowDocument =
        ShadowDocument(doc.fields + (path.first() to putInto(doc[path.first()], path.drop(1), value)))

    private fun putInto(existing: ShadowValue?, path: List<String>, value: ShadowValue): ShadowValue {
        if (path.isEmpty()) return value
        val fields = (existing as? ShadowValue.Obj)?.fields.orEmpty()
        return ShadowValue.Obj(fields + (path.first() to putInto(fields[path.first()], path.drop(1), value)))
    }

    /** Слой без ключей каталога: то, что форма не редактирует (например `workHours`, `timezone`), сохраняется как есть. */
    private fun stripCatalog(layer: ShadowLayer): ShadowLayer {
        var doc = layer.document
        ProfileFields.ALL.forEach { doc = drop(doc, it.path) }
        val removed = layer.removed.filterNot { r ->
            ProfileFields.ALL.any { it.path.take(r.size) == r || r.take(it.path.size) == it.path }
        }.toSet()
        return ShadowLayer(doc, removed)
    }

    private fun drop(doc: ShadowDocument, path: List<String>): ShadowDocument {
        val head = path.first()
        val child = doc[head] as? ShadowValue.Obj
        return when {
            path.size == 1 -> ShadowDocument(doc.fields - head)
            child == null -> doc
            else -> drop(ShadowDocument(child.fields), path.drop(1)).fields.let { cleaned ->
                ShadowDocument(if (cleaned.isEmpty()) doc.fields - head else doc.fields + (head to ShadowValue.Obj(cleaned)))
            }
        }
    }

    private companion object {
        const val DEFAULT_INTERVAL = 30
    }
}

/** Итог сохранения слоя. */
sealed interface ProfileSaveResult {
    data class Saved(val layer: ProfileLayer) : ProfileSaveResult

    data class Invalid(val errors: Map<String, String>) : ProfileSaveResult

    /** Версия изменилась на сервере (409): правки не применены, слой нужно перечитать. */
    data object Conflict : ProfileSaveResult

    data class Failed(val error: ConsoleError) : ProfileSaveResult
}

/** Проверка итогового документа и `PUT` с ожидаемой версией. */
class SaveProfile(private val repository: ProfilesRepository, private val editor: ProfileEditor) {
    suspend operator fun invoke(base: ProfileLayer, lower: List<ProfileLayer>, layer: ShadowLayer): ProfileSaveResult {
        val errors = editor.validate(lower.map { it.layer }, layer)
        if (errors.isNotEmpty()) return ProfileSaveResult.Invalid(errors)
        return when (val result = repository.save(base.ref, layer, base.version)) {
            is Outcome.Success -> ProfileSaveResult.Saved(result.value)
            is Outcome.Failure -> when (val e = result.error) {
                is ConsoleError.Conflict -> ProfileSaveResult.Conflict
                is ConsoleError.Validation -> ProfileSaveResult.Invalid(mapOf((e.field ?: "") to e.message))
                else -> ProfileSaveResult.Failed(e)
            }
        }
    }
}
