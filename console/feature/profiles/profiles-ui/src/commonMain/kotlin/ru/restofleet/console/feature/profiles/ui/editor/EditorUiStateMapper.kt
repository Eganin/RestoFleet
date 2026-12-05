package ru.restofleet.console.feature.profiles.ui.editor

import ru.restofleet.console.core.common.ConsoleError
import ru.restofleet.console.feature.profiles.domain.AppliedReport
import ru.restofleet.console.feature.profiles.domain.FieldEdit
import ru.restofleet.console.feature.profiles.domain.ProfileEditor
import ru.restofleet.console.feature.profiles.domain.ProfileErrors
import ru.restofleet.console.feature.profiles.domain.ProfileFields
import ru.restofleet.console.feature.profiles.domain.ProfileLayer
import ru.restofleet.shared.kernel.Outcome

class EditorUiStateMapper(private val editor: ProfileEditor) {
    fun map(s: EditorSession): EditorUiState {
        val data = s.data
        return EditorUiState(
            title = s.title,
            versionText = data?.current?.let(::versionText).orEmpty(),
            loading = s.loading,
            loadErrorText = s.loadError?.let { if (it == ConsoleError.Network) "Нет связи с сервером" else "Не удалось загрузить профиль" },
            readOnly = !s.canWrite,
            mode = s.mode,
            rows = if (s.mode == EditorMode.Form) rows(s) else emptyList(),
            json = s.json,
            formErrorText = s.errors[""]?.let(::errorText),
            appliedText = s.applied?.let { "Применено ${it.applied} из ${it.total}" },
            pending = s.applied?.let(::pending).orEmpty(),
            appliedErrors = s.applied?.errors.orEmpty(),
            canSave = s.canWrite && !s.saving && !s.loading && data != null,
            saving = s.saving,
            saveErrorText = s.saveError?.let(::saveText),
            noticeText = when (s.notice) {
                EditorNotice.Saved -> "Сохранено. Изменение попадёт в журнал аудита."
                EditorNotice.ConflictReloaded ->
                    "Профиль уже изменён другим пользователем: загружена актуальная версия, ваши правки не сохранены."
                null -> null
            },
            canRevert = s.canWrite && !s.saving && data != null && (s.mode == EditorMode.Json || s.edit != editor.open(data.current.layer)),
        )
    }

    private fun versionText(layer: ProfileLayer): String =
        if (layer.version == 0L) "Слоя ещё нет — создаётся при первом сохранении" else "v${layer.version} · ${layer.updatedBy.orEmpty()}"

    private fun rows(s: EditorSession): List<FieldRowUi> {
        val data = s.data
        val edit = s.edit
        if (data == null || edit == null) return emptyList()
        // Итог пересчитывается по текущему вводу; пока ввод не разбирается, показывается сохранённый слой
        val live = (editor.toLayer(edit) as? Outcome.Success)?.value ?: data.current.layer
        val views = editor.views(data.lower, data.current, live).associateBy { it.field.key }
        return ProfileFields.ALL.map { f ->
            val e = edit.fields[f.key] ?: FieldEdit()
            val v = views.getValue(f.key)
            FieldRowUi(
                key = f.key,
                title = f.title,
                kind = f.kind,
                setHere = e.setHere,
                removed = e.removed,
                text = e.text,
                errorText = s.errors[f.key]?.let(::errorText),
                effective = v.effective ?: "—",
                sourceText = when {
                    e.removed -> "удалено в этом слое"
                    v.source == s.ref.scope && e.setHere -> "задано здесь"
                    v.source != null -> "наследуется · ${v.source!!.title}"
                    else -> "не задано"
                },
                inheritedText = v.inherited?.let { "Нижний слой (${v.inheritedFrom?.title.orEmpty()}): $it" },
            )
        }
    }

    private fun pending(r: AppliedReport): List<String> = r.pending.map { "${it.name ?: it.deviceId} — ${reasonText(it.reason)}" }

    private fun reasonText(reason: String) = when (reason) {
        "offline" -> "офлайн"
        "not_applied" -> "ещё не применило"
        "delta" -> "есть расхождение с желаемым"
        "errors" -> "ошибки применения"
        else -> reason
    }

    private fun errorText(code: String) = when (code) {
        ProfileErrors.NOT_A_NUMBER -> "Нужно число"
        ProfileErrors.OUT_OF_RANGE -> "Вне допустимого диапазона"
        ProfileErrors.INVALID_PACKAGE -> "Неверное имя пакета (например, com.android.chrome)"
        ProfileErrors.INVALID_JSON -> "Неверный JSON"
        ProfileErrors.NOT_A_BOOLEAN -> "Нужно true или false"
        ProfileErrors.PROBE -> "Цели проверок: нужны уникальные id и адрес (кроме gateway)"
        ProfileErrors.KIOSK_PKG_REQUIRED -> "Для включённого киоска нужен пакет приложения"
        else -> "Сервер отклонил значение: $code"
    }

    private fun saveText(e: ConsoleError) = when (e) {
        ConsoleError.Network -> "Нет связи с сервером, профиль не сохранён"
        ConsoleError.Forbidden -> "Недостаточно прав для изменения профиля"
        else -> "Не удалось сохранить профиль"
    }
}
