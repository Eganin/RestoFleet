package ru.restofleet.console.feature.profiles.ui.editor

import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Test
import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.core.common.ObservePermissions
import ru.restofleet.console.core.common.Rights
import ru.restofleet.console.core.common.UserPermissions
import ru.restofleet.console.feature.profiles.domain.AppliedReport
import ru.restofleet.console.feature.profiles.domain.LoadApplied
import ru.restofleet.console.feature.profiles.domain.LoadProfileEditor
import ru.restofleet.console.feature.profiles.domain.PendingDevice
import ru.restofleet.console.feature.profiles.domain.ProfileCodec
import ru.restofleet.console.feature.profiles.domain.ProfileEditor
import ru.restofleet.console.feature.profiles.domain.ProfileFields
import ru.restofleet.console.feature.profiles.domain.ProfileLayer
import ru.restofleet.console.feature.profiles.domain.ProfileRef
import ru.restofleet.console.feature.profiles.domain.ProfileScope
import ru.restofleet.console.feature.profiles.domain.ProfilesRepository
import ru.restofleet.console.feature.profiles.domain.ProfileTree
import ru.restofleet.console.feature.profiles.domain.SaveProfile
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import ru.restofleet.shared.protocol.ShadowJson
import ru.restofleet.shared.shadow.ShadowLayer
import ru.restofleet.shared.shadow.ShadowValue

private class JsonCodec : ProfileCodec {
    override fun renderLayer(layer: ShadowLayer) = RfJson.encodeToString(JsonObject.serializer(), ShadowJson.layerToJson(layer))

    override fun parseLayer(text: String): Outcome<ShadowLayer, ConsoleError> = runCatching {
        Outcome.Success(ShadowJson.layerFromJson(RfJson.parseToJsonElement(text) as JsonObject))
    }.getOrElse { Outcome.Failure(ConsoleError.InvalidInput(null, "invalid_json")) }

    override fun renderValue(value: ShadowValue) = RfJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), ShadowJson.toElement(value))

    override fun parseValue(text: String): ShadowValue? = runCatching { ShadowJson.fromElement(RfJson.parseToJsonElement(text)) }.getOrNull()
}

class ProfileEditorTest {
    private val codec = JsonCodec()
    private val editor = ProfileEditor(codec)
    private val permissions = UserPermissions()
    private val kitchen = ProfileRef(ProfileScope.Role, "kitchen")

    private fun layer(json: String) = ShadowJson.layerFromJson(RfJson.parseToJsonElement(json) as JsonObject)
    private val global = ProfileLayer(ProfileRef.GLOBAL, layer("""{"telemetry":{"intervalSec":15},"thresholds":{"batteryLowPct":20}}"""), 3, 1L, "admin")

    private class Repo : ProfilesRepository {
        val layers = mutableMapOf<ProfileRef, ProfileLayer>()
        var saveResult: Outcome<ProfileLayer, ConsoleError>? = null
        val saved = mutableListOf<Triple<ProfileRef, ShadowLayer, Long>>()
        var applied: Outcome<AppliedReport, ConsoleError> = Outcome.Success(AppliedReport(1, 2, listOf(PendingDevice("d1", "Кухня 1", "offline"), PendingDevice("d2", null, "errors")), listOf("kiosk:x")))
        var loadFail = false
        override suspend fun tree(): Outcome<ProfileTree, ConsoleError> = Outcome.Success(ProfileTree(emptyList(), emptySet()))
        override suspend fun layer(ref: ProfileRef): Outcome<ProfileLayer, ConsoleError> =
            if (loadFail) Outcome.Failure(ConsoleError.Network) else Outcome.Success(layers[ref] ?: ProfileLayer(ref, ShadowLayer.EMPTY, 0, null, null))
        override suspend fun save(ref: ProfileRef, layer: ShadowLayer, expectedVersion: Long): Outcome<ProfileLayer, ConsoleError> {
            saved += Triple(ref, layer, expectedVersion)
            val result = saveResult ?: Outcome.Success(ProfileLayer(ref, layer, expectedVersion + 1, 5L, "support"))
            if (result is Outcome.Success) layers[ref] = result.value
            return result
        }
        override suspend fun applied(ref: ProfileRef) = applied
    }

    private fun vm(repo: Repo, ref: ProfileRef = kitchen, rights: List<String> = listOf(Rights.PROFILE_WRITE)): ProfileEditorViewModel {
        permissions.set(rights)
        return ProfileEditorViewModel(
            ref, "Роль · Кухня", LoadProfileEditor(repo), SaveProfile(repo, editor), LoadApplied(repo), editor,
            ObservePermissions(permissions), CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )
    }

    private fun repo() = Repo().apply { layers[ProfileRef.GLOBAL] = global }

    private fun EditorUiState.row(key: String) = rows.first { it.key == key }

    @Test
    fun `an empty layer shows inherited values with their source and the applied report`() = runTest {
        val vm = vm(repo())

        val ui = vm.uiState.value
        assertThat(ui.title).isEqualTo("Роль · Кухня")
        assertThat(ui.versionText).contains("Слоя ещё нет")
        val interval = ui.row(ProfileFields.INTERVAL)
        assertThat(interval.setHere).isFalse()
        assertThat(interval.effective).isEqualTo("15")
        assertThat(interval.sourceText).isEqualTo("наследуется · глобальный")
        assertThat(interval.inheritedText).isEqualTo("Нижний слой (глобальный): 15")
        assertThat(ui.row(ProfileFields.ALLOWED_APPS).sourceText).isEqualTo("не задано")
        assertThat(ui.appliedText).isEqualTo("Применено 1 из 2")
        assertThat(ui.pending).containsExactly("Кухня 1 — офлайн", "d2 — ошибки применения").inOrder()
        assertThat(ui.appliedErrors).containsExactly("kiosk:x")
        assertThat(ui.canSave).isTrue()
        assertThat(ui.readOnly).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `setting a field here overrides the lower value live and save sends the layer with the version`() = runTest {
        val repo = repo()
        val vm = vm(repo)

        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "30"))
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).effective).isEqualTo("30")
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).sourceText).isEqualTo("задано здесь")
        assertThat(vm.uiState.value.canRevert).isTrue()

        vm.onIntent(EditorIntent.User.Save)

        val (ref, saved, version) = repo.saved.single()
        assertThat(ref).isEqualTo(kitchen)
        assertThat(version).isEqualTo(0)
        assertThat(saved.document["telemetry"]).isEqualTo(ShadowValue.Obj(mapOf("intervalSec" to ShadowValue.Num(30.0))))
        assertThat(vm.uiState.value.noticeText).startsWith("Сохранено")
        assertThat(vm.uiState.value.versionText).isEqualTo("v1 · support")
        assertThat(vm.uiState.value.canRevert).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `switching off set here returns to the inherited value, removal hides it`() = runTest {
        val vm = vm(repo())
        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.BATTERY, "35"))
        vm.onIntent(EditorIntent.User.SetHere(ProfileFields.BATTERY, false))
        assertThat(vm.uiState.value.row(ProfileFields.BATTERY).effective).isEqualTo("20")

        vm.onIntent(EditorIntent.User.Remove(ProfileFields.BATTERY, true))
        val row = vm.uiState.value.row(ProfileFields.BATTERY)
        assertThat(row.removed).isTrue()
        assertThat(row.effective).isEqualTo("—")
        assertThat(row.sourceText).isEqualTo("удалено в этом слое")
        vm.onIntent(EditorIntent.User.SetHere(ProfileFields.BATTERY, true))
        assertThat(vm.uiState.value.row(ProfileFields.BATTERY).removed).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `invalid input is shown at the field and nothing is sent`() = runTest {
        val repo = repo()
        val vm = vm(repo)

        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "abc"))
        vm.onIntent(EditorIntent.User.Save)
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).errorText).isEqualTo("Нужно число")

        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "5"))
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).errorText).isNull()
        vm.onIntent(EditorIntent.User.Save)
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).errorText).isEqualTo("Вне допустимого диапазона")
        assertThat(repo.saved).isEmpty()
        vm.onDestroy()
    }

    @Test
    fun `json mode renders the layer, edits it and saves the parsed layer`() = runTest {
        val repo = repo()
        val vm = vm(repo)
        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "40"))

        vm.onIntent(EditorIntent.User.ModeChanged(EditorMode.Json))
        assertThat(vm.uiState.value.mode).isEqualTo(EditorMode.Json)
        assertThat(vm.uiState.value.json).contains("\"intervalSec\":40")
        assertThat(vm.uiState.value.rows).isEmpty()

        vm.onIntent(EditorIntent.User.JsonChanged("""{"watchedApps":null,"thresholds":{"tempHighC":50}}"""))
        vm.onIntent(EditorIntent.User.Save)

        assertThat(repo.saved.single().second.removed).containsExactly(listOf("watchedApps"))
        vm.onIntent(EditorIntent.User.ModeChanged(EditorMode.Form))
        assertThat(vm.uiState.value.row(ProfileFields.TEMP).text).isEqualTo("50")
        vm.onDestroy()
    }

    @Test
    fun `broken json blocks switching and saving`() = runTest {
        val repo = repo()
        val vm = vm(repo)
        vm.onIntent(EditorIntent.User.ModeChanged(EditorMode.Json))
        vm.onIntent(EditorIntent.User.JsonChanged("{"))

        vm.onIntent(EditorIntent.User.ModeChanged(EditorMode.Form))
        assertThat(vm.uiState.value.mode).isEqualTo(EditorMode.Json)
        assertThat(vm.uiState.value.formErrorText).isEqualTo("Неверный JSON")
        vm.onIntent(EditorIntent.User.Save)
        assertThat(repo.saved).isEmpty()
        vm.onDestroy()
    }

    @Test
    fun `a version conflict reloads the layer with a warning`() = runTest {
        val repo = repo()
        val vm = vm(repo)
        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "30"))
        repo.saveResult = Outcome.Failure(ConsoleError.Conflict("version"))
        repo.layers[kitchen] = ProfileLayer(kitchen, layer("""{"telemetry":{"intervalSec":99}}"""), 5, 9L, "other")

        vm.onIntent(EditorIntent.User.Save)

        val ui = vm.uiState.value
        assertThat(ui.noticeText).contains("уже изменён другим пользователем")
        assertThat(ui.row(ProfileFields.INTERVAL).text).isEqualTo("99")
        assertThat(ui.versionText).isEqualTo("v5 · other")
        vm.onDestroy()
    }

    @Test
    fun `failures - save error, load error and the applied report that cannot be read`() = runTest {
        val repo = repo().apply { saveResult = Outcome.Failure(ConsoleError.Network); applied = Outcome.Failure(ConsoleError.Network) }
        val vm = vm(repo)
        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "30"))
        vm.onIntent(EditorIntent.User.Save)
        assertThat(vm.uiState.value.saveErrorText).isEqualTo("Нет связи с сервером, профиль не сохранён")
        assertThat(vm.uiState.value.appliedText).isNull()
        vm.onIntent(EditorIntent.User.RefreshApplied)
        vm.onDestroy()

        val failing = vm(Repo().apply { loadFail = true })
        assertThat(failing.uiState.value.loadErrorText).isEqualTo("Нет связи с сервером")
        failing.onIntent(EditorIntent.User.Refresh)
        failing.onDestroy()
    }

    @Test
    fun `without the write right the editor is read only, the global layer needs the global right`() = runTest {
        val viewer = vm(repo(), rights = emptyList())
        viewer.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "30"))
        assertThat(viewer.uiState.value.readOnly).isTrue()
        assertThat(viewer.uiState.value.row(ProfileFields.INTERVAL).setHere).isFalse()
        assertThat(viewer.uiState.value.canSave).isFalse()
        viewer.onDestroy()

        val repo = repo()
        val supportOnGlobal = vm(repo, ProfileRef.GLOBAL, rights = listOf(Rights.PROFILE_WRITE))
        assertThat(supportOnGlobal.uiState.value.readOnly).isTrue()
        supportOnGlobal.onDestroy()
        val admin = vm(repo, ProfileRef.GLOBAL, rights = listOf(Rights.PROFILE_WRITE, Rights.PROFILE_WRITE_GLOBAL))
        assertThat(admin.uiState.value.readOnly).isFalse()
        assertThat(admin.uiState.value.row(ProfileFields.INTERVAL).sourceText).isEqualTo("задано здесь")
        admin.onDestroy()
    }

    @Test
    fun `revert returns to the saved layer`() = runTest {
        val vm = vm(repo())
        vm.onIntent(EditorIntent.User.TextChanged(ProfileFields.INTERVAL, "30"))
        vm.onIntent(EditorIntent.User.Revert)
        assertThat(vm.uiState.value.row(ProfileFields.INTERVAL).setHere).isFalse()
        assertThat(vm.uiState.value.canRevert).isFalse()
        vm.onDestroy()
    }

    @Test
    fun `reducer table`() {
        val s = EditorSession(kitchen, "t")
        assertThat(reducer().reduce(EditorAction.LoadStarted, s).loading).isTrue()
        assertThat(reducer().reduce(EditorAction.LoadFailed(ConsoleError.Network), s).loadError).isEqualTo(ConsoleError.Network)
        assertThat(reducer().reduce(EditorAction.AppliedFailed, s).appliedFailed).isTrue()
        assertThat(reducer().reduce(EditorAction.SaveStarted, s).saving).isTrue()
        assertThat(reducer().reduce(EditorAction.Errors(mapOf("a" to "b")), s.copy(saving = true)).saving).isFalse()
        assertThat(reducer().reduce(EditorAction.JsonEdited("{}"), s.copy(errors = mapOf("" to "x"))).errors).isEmpty()
    }

    private fun reducer() = EditorReducer()
}
