package ru.restofleet.console.core.ui

/** Итог сохранения файла (RV-12, реш. 780): экран сообщает пользователю каждый исход, кроме отмены. */
enum class SaveResult { SAVED, CANCELLED, FAILED, UNSUPPORTED }

/**
 * Сохранение файла по выбору пользователя (CSV отчётов, FR-CN-14). Desktop — системный диалог «Сохранить как»;
 * на Android фича отчётов не подключается (реш. 623), там вызов ничего не делает — [SaveResult.UNSUPPORTED].
 * Не бросает: сбой записи (нет прав, диск заполнен) — [SaveResult.FAILED].
 */
expect object FileSaver {
    fun save(suggestedName: String, bytes: ByteArray): SaveResult
}
