package ru.restofleet.console.feature.profiles.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.shadow.ShadowDocument
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue

/** Настоящий JSON из контракта: проверяется то же преобразование, что в `-data`. */
private class JsonCodec : ProfileCodec {
    override fun renderLayer(layer: ShadowLayer) = RfJson.encodeToString(JsonObject.serializer(), ShadowJson.layerToJson(layer))

    override fun parseLayer(text: String): Outcome<ShadowLayer, ConsoleError> = runCatching {
        Outcome.Success(ShadowJson.layerFromJson(RfJson.parseToJsonElement(text) as JsonObject))
    }.getOrElse { Outcome.Failure(ConsoleError.Validation(null, "bad json")) }

    override fun renderValue(value: ShadowValue) = RfJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), ShadowJson.toElement(value))

    override fun parseValue(text: String): ShadowValue? = runCatching { ShadowJson.fromElement(RfJson.parseToJsonElement(text)) }.getOrNull()
}

class ProfilesDomainTest {
    private val codec = JsonCodec()
    private val editor = ProfileEditor(codec)

    private fun layer(json: String, removed: Set<List<String>> = emptySet()) =
        ShadowJson.layerFromJson(RfJson.parseToJsonElement(json) as JsonObject).let { it.copy(removed = it.removed + removed) }

    private fun profile(ref: ProfileRef, json: String, version: Long = 1) = ProfileLayer(ref, layer(json), version, 1L, "admin")

    private val global = profile(ProfileRef.GLOBAL, """{"telemetry":{"intervalSec":15},"thresholds":{"batteryLowPct":20,"tempHighC":48},"watchedApps":["com.android.chrome"]}""")
    private val kitchen = ProfileRef(ProfileScope.Role, "kitchen")

    private fun view(views: List<FieldView>, key: String) = views.first { it.field.key == key }

    @Test
    fun `visible values and the layer they come from - table`() {
        val role = profile(kitchen, """{"telemetry":{"intervalSec":30},"kiosk":{"enabled":true,"pkg":"com.android.chrome"}}""")

        val views = editor.views(listOf(global), role)

        val interval = view(views, ProfileFields.INTERVAL)
        assertThat(interval.effective).isEqualTo("30")
        assertThat(interval.source).isEqualTo(ProfileScope.Role)
        assertThat(interval.inherited).isEqualTo("15")
        assertThat(interval.inheritedFrom).isEqualTo(ProfileScope.Global)

        val battery = view(views, ProfileFields.BATTERY)
        assertThat(battery.effective).isEqualTo("20")
        assertThat(battery.source).isEqualTo(ProfileScope.Global)
        assertThat(battery.inherited).isEqualTo("20")

        val kiosk = view(views, ProfileFields.KIOSK_ENABLED)
        assertThat(kiosk.effective).isEqualTo("true")
        assertThat(kiosk.source).isEqualTo(ProfileScope.Role)
        assertThat(kiosk.inherited).isNull()

        val nothing = view(views, ProfileFields.ALLOWED_APPS)
        assertThat(nothing.effective).isNull()
        assertThat(nothing.source).isNull()

        assertThat(view(views, ProfileFields.TEMP).effective).isEqualTo("48")
        assertThat(view(views, ProfileFields.WATCHED_APPS).effective).isEqualTo("com.android.chrome")
        assertThat(views).hasSize(ProfileFields.ALL.size)
    }

    @Test
    fun `an explicit removal hides the lower value and has no source`() {
        val role = ProfileLayer(kitchen, layer("""{"watchedApps":null}"""), 2, 1L, "admin")

        val watched = view(editor.views(listOf(global), role), ProfileFields.WATCHED_APPS)

        assertThat(watched.effective).isNull()
        assertThat(watched.source).isNull()
        assertThat(watched.inherited).isEqualTo("com.android.chrome")
    }

    @Test
    fun `views of a global layer have no lower layers, an edited layer is shown instead of the stored one`() {
        val own = profile(ProfileRef.GLOBAL, """{"thresholds":{"fgAbsentMin":5}}""")
        val views = editor.views(emptyList(), own)
        assertThat(view(views, ProfileFields.FG_ABSENT).source).isEqualTo(ProfileScope.Global)
        assertThat(view(views, ProfileFields.FG_ABSENT).inherited).isNull()

        val edited = editor.views(listOf(global), profile(kitchen, "{}"), layer("""{"thresholds":{"batteryLowPct":35}}"""))
        assertThat(view(edited, ProfileFields.BATTERY).effective).isEqualTo("35")
        assertThat(view(edited, ProfileFields.BATTERY).source).isEqualTo(ProfileScope.Role)
    }

    @Test
    fun `open and back keeps untouched keys and unknown ones`() {
        val source = layer(
            """{"telemetry":{"intervalSec":45},"kiosk":{"enabled":false},"watchedApps":["a.b","c.d"],
                "workHours":{"days":{"mon":[{"from":"09:00","to":"18:00"}]}},"timezone":"Europe/Moscow","thresholds":{"extra":1}}""",
            removed = setOf(listOf("allowedApps"), listOf("custom")),
        )

        val edit = editor.open(source)
        val back = (editor.toLayer(edit) as Outcome.Success).value

        assertThat(edit.fields.getValue(ProfileFields.INTERVAL)).isEqualTo(FieldEdit(setHere = true, text = "45"))
        assertThat(edit.fields.getValue(ProfileFields.KIOSK_ENABLED).text).isEqualTo("false")
        assertThat(edit.fields.getValue(ProfileFields.WATCHED_APPS).text).isEqualTo("a.b\nc.d")
        assertThat(edit.fields.getValue(ProfileFields.ALLOWED_APPS)).isEqualTo(FieldEdit(setHere = false, removed = true))
        assertThat(edit.fields.getValue(ProfileFields.BATTERY)).isEqualTo(FieldEdit())
        assertThat(back.document).isEqualTo(source.document)
        assertThat(back.removed).containsExactly(listOf("allowedApps"), listOf("custom"))
    }

    @Test
    fun `form to layer parses every kind and reports errors by field`() {
        val edit = editor.open(ShadowLayer.EMPTY).let {
            it.copy(
                fields = it.fields + mapOf(
                    ProfileFields.INTERVAL to FieldEdit(true, text = " 60 "),
                    ProfileFields.KIOSK_ENABLED to FieldEdit(true, text = "TRUE"),
                    ProfileFields.KIOSK_PKG to FieldEdit(true, text = " com.android.chrome "),
                    ProfileFields.WATCHED_APPS to FieldEdit(true, text = "a.b, c.d\n a.b \n"),
                    ProfileFields.PROBES to FieldEdit(true, text = """[{"id":"api","type":"http","url":"https://x"}]"""),
                    ProfileFields.ALLOWED_APPS to FieldEdit(false, removed = true),
                ),
            )
        }

        val layer = (editor.toLayer(edit) as Outcome.Success).value

        assertThat(layer.document["telemetry"]).isEqualTo(ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(60.0))))
        assertThat(layer.document["kiosk"]).isEqualTo(ShadowValue.Obj(mapOf("enabled" to ShadowValue.Bool(true), "pkg" to ShadowValue.Str("com.android.chrome"))))
        assertThat(layer.document["watchedApps"]).isEqualTo(ShadowValue.List(listOf(ShadowValue.Str("a.b"), ShadowValue.Str("c.d"))))
        assertThat((layer.document["probes"] as ShadowValue.List).items).hasSize(1)
        assertThat(layer.removed).containsExactly(listOf("allowedApps"))

        val bad = edit.copy(
            fields = edit.fields + mapOf(
                ProfileFields.INTERVAL to FieldEdit(true, text = "abc"),
                ProfileFields.KIOSK_ENABLED to FieldEdit(true, text = "maybe"),
                ProfileFields.PROBES to FieldEdit(true, text = "[{"),
            ),
        )
        val errors = (editor.toLayer(bad) as Outcome.Failure).error
        assertThat(errors).containsExactly(
            ProfileFields.INTERVAL, ProfileErrors.NOT_A_NUMBER,
            ProfileFields.KIOSK_ENABLED, ProfileErrors.NOT_A_BOOLEAN,
            ProfileFields.PROBES, ProfileErrors.INVALID_JSON,
        )
    }

    @Test
    fun `validation of the merged document - table`() {
        fun errors(json: String, lower: List<ProfileLayer> = emptyList()) = editor.validate(lower.map { it.layer }, layer(json))

        assertThat(errors("{}")).isEmpty()
        assertThat(errors("""{"telemetry":{"intervalSec":60},"thresholds":{"batteryLowPct":20,"tempHighC":45,"fgAbsentMin":10},"watchedApps":["com.android.chrome"]}""")).isEmpty()
        assertThat(errors("""{"telemetry":{"intervalSec":5}}""")).containsExactly(ProfileFields.INTERVAL, ProfileErrors.OUT_OF_RANGE)
        assertThat(errors("""{"telemetry":{"intervalSec":5000}}""")).containsExactly(ProfileFields.INTERVAL, ProfileErrors.OUT_OF_RANGE)
        assertThat(errors("""{"thresholds":{"batteryLowPct":0,"tempHighC":95,"fgAbsentMin":181}}""")).containsExactly(
            ProfileFields.BATTERY, ProfileErrors.OUT_OF_RANGE, ProfileFields.TEMP, ProfileErrors.OUT_OF_RANGE, ProfileFields.FG_ABSENT, ProfileErrors.OUT_OF_RANGE,
        )
        assertThat(errors("""{"watchedApps":["Not A Package"]}""")).containsExactly(ProfileFields.WATCHED_APPS, ProfileErrors.INVALID_PACKAGE)
        assertThat(errors("""{"allowedApps":["x"]}""")).containsExactly(ProfileFields.ALLOWED_APPS, ProfileErrors.INVALID_PACKAGE)
        assertThat(errors("""{"probes":[{"id":"a","type":"http","url":""}]}""")).containsExactly(ProfileFields.PROBES, ProfileErrors.PROBE)
        assertThat(errors("""{"probes":[{"id":"a","type":"gateway","url":""}]}""")).isEmpty()
        assertThat(errors("""{"probes":[{"id":"a","url":"u"},{"id":"a","url":"v"}]}""")).containsExactly(ProfileFields.PROBES, ProfileErrors.PROBE)
        assertThat(errors("""{"probes":["str"]}""")).containsExactly(ProfileFields.PROBES, ProfileErrors.PROBE)
        assertThat(errors("""{"kiosk":{"enabled":true}}""")).containsExactly(ProfileFields.KIOSK_PKG, ProfileErrors.KIOSK_PKG_REQUIRED)
        assertThat(errors("""{"kiosk":{"enabled":true,"pkg":"com.android.chrome"}}""")).isEmpty()
        assertThat(errors("""{"kiosk":{"enabled":false}}""")).isEmpty()
        // нижний слой тоже проверяется: итог = global ⊕ слой
        assertThat(errors("""{"kiosk":{"enabled":true}}""", listOf(profile(ProfileRef.GLOBAL, """{"kiosk":{"pkg":"com.android.chrome"}}""")))).isEmpty()
        assertThat(errors("""{"telemetry":{"intervalSec":60}}""", listOf(profile(ProfileRef.GLOBAL, """{"watchedApps":["bad name"]}""")))).containsExactly(ProfileFields.WATCHED_APPS, ProfileErrors.INVALID_PACKAGE)
    }

    @Test
    fun `merged document applies removals of the layer`() {
        val doc = editor.merged(listOf(global.layer), layer("""{"watchedApps":null,"thresholds":{"tempHighC":50}}"""))

        assertThat(doc["watchedApps"]).isNull()
        assertThat(((doc["thresholds"] as ShadowValue.Obj).fields["tempHighC"] as ShadowValue.Num).value).isEqualTo(50.0)
        assertThat(((doc["thresholds"] as ShadowValue.Obj).fields["batteryLowPct"] as ShadowValue.Num).value).isEqualTo(20.0)
        assertThat(ShadowDocument.EMPTY.isEmpty).isTrue()
    }

    private class FakeRepo : ProfilesRepository {
        val layers = mutableMapOf<ProfileRef, ProfileLayer>()
        var saveResult: Outcome<ProfileLayer, ConsoleError>? = null
        val saved = mutableListOf<Triple<ProfileRef, ShadowLayer, Long>>()
        var failFor: ProfileRef? = null
        var appliedResult: Outcome<AppliedReport, ConsoleError> = Outcome.Success(AppliedReport(3, 4, emptyList(), emptyList()))
        override suspend fun tree(): Outcome<ProfileTree, ConsoleError> = Outcome.Success(ProfileTree(emptyList(), layers.keys))
        override suspend fun layer(ref: ProfileRef): Outcome<ProfileLayer, ConsoleError> =
            if (ref == failFor) Outcome.Failure(ConsoleError.Network) else Outcome.Success(layers[ref] ?: ProfileLayer(ref, ShadowLayer.EMPTY, 0, null, null))
        override suspend fun save(ref: ProfileRef, layer: ShadowLayer, expectedVersion: Long): Outcome<ProfileLayer, ConsoleError> {
            saved += Triple(ref, layer, expectedVersion)
            return saveResult ?: Outcome.Success(ProfileLayer(ref, layer, expectedVersion + 1, 2L, "admin"))
        }
        override suspend fun applied(ref: ProfileRef) = appliedResult
    }

    @Test
    fun `editor data of a restaurant layer carries the global layer below it`() = runTest {
        val repo = FakeRepo().apply { layers[ProfileRef.GLOBAL] = global }
        val restaurant = ProfileRef(ProfileScope.Restaurant, "r1")

        val data = (LoadProfileEditor(repo)(restaurant) as Outcome.Success).value

        assertThat(data.current.version).isEqualTo(0)
        assertThat(data.lower.map { it.ref }).containsExactly(ProfileRef.GLOBAL)
        val globalData = (LoadProfileEditor(repo)(ProfileRef.GLOBAL) as Outcome.Success).value
        assertThat(globalData.lower).isEmpty()
        assertThat(globalData.current).isEqualTo(global)
    }

    @Test
    fun `editor data fails when any needed layer fails`() = runTest {
        val repo = FakeRepo().apply { failFor = kitchen }
        assertThat(LoadProfileEditor(repo)(kitchen)).isEqualTo(Outcome.Failure(ConsoleError.Network))
        repo.failFor = ProfileRef.GLOBAL
        assertThat(LoadProfileEditor(repo)(kitchen)).isEqualTo(Outcome.Failure(ConsoleError.Network))
    }

    @Test
    fun `tree and applied pass through`() = runTest {
        val repo = FakeRepo().apply { layers[ProfileRef.GLOBAL] = global }
        assertThat((LoadProfileTree(repo)() as Outcome.Success).value.existing).containsExactly(ProfileRef.GLOBAL)
        assertThat(LoadApplied(repo)(kitchen)).isEqualTo(Outcome.Success(AppliedReport(3, 4, emptyList(), emptyList())))
    }

    @Test
    fun `save validates first, then puts with the expected version`() = runTest {
        val repo = FakeRepo()
        val save = SaveProfile(repo, editor)
        val base = ProfileLayer(kitchen, ShadowLayer.EMPTY, 7, null, null)

        val invalid = save(base, listOf(global), layer("""{"thresholds":{"batteryLowPct":0}}"""))
        assertThat(invalid).isEqualTo(ProfileSaveResult.Invalid(mapOf(ProfileFields.BATTERY to ProfileErrors.OUT_OF_RANGE)))
        assertThat(repo.saved).isEmpty()

        val saved = save(base, listOf(global), layer("""{"telemetry":{"intervalSec":30}}"""))
        assertThat((saved as ProfileSaveResult.Saved).layer.version).isEqualTo(8)
        assertThat(repo.saved.single().third).isEqualTo(7)
    }

    @Test
    fun `save maps conflict, server validation and failures`() = runTest {
        val repo = FakeRepo()
        val save = SaveProfile(repo, editor)
        val base = ProfileLayer(kitchen, ShadowLayer.EMPTY, 7, null, null)
        val ok = layer("""{"telemetry":{"intervalSec":30}}""")

        repo.saveResult = Outcome.Failure(ConsoleError.Conflict("version"))
        assertThat(save(base, emptyList(), ok)).isEqualTo(ProfileSaveResult.Conflict)
        repo.saveResult = Outcome.Failure(ConsoleError.Validation("probes", "empty_url"))
        assertThat(save(base, emptyList(), ok)).isEqualTo(ProfileSaveResult.Invalid(mapOf("probes" to "empty_url")))
        repo.saveResult = Outcome.Failure(ConsoleError.Validation(null, "bad"))
        assertThat(save(base, emptyList(), ok)).isEqualTo(ProfileSaveResult.Invalid(mapOf("" to "bad")))
        repo.saveResult = Outcome.Failure(ConsoleError.Forbidden)
        assertThat(save(base, emptyList(), ok)).isEqualTo(ProfileSaveResult.Failed(ConsoleError.Forbidden))
    }

    @Test
    fun `scopes, refs and field catalog`() {
        assertThat(ProfileRef.GLOBAL.isGlobal).isTrue()
        assertThat(kitchen.isGlobal).isFalse()
        assertThat(ProfileScope.entries.map { it.wire }).containsExactly("global", "restaurant", "role", "device").inOrder()
        assertThat(ProfileFields.ALL.map { it.key }.toSet()).hasSize(ProfileFields.ALL.size)
        assertThat(ProfileFields.byKey("kiosk.pkg")!!.kind).isEqualTo(FieldKind.Text)
        assertThat(ProfileFields.byKey("nope")).isNull()
    }
}
