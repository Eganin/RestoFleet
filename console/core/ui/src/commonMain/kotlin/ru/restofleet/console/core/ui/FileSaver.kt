package ru.restofleet.console.core.ui

/**
 * Сохранение файла по выбору пользователя (CSV отчётов, FR-CN-14). Desktop — системный диалог «Сохранить как»;
 * на Android фича отчётов не подключается (реш. 623), там вызов ничего не делает и возвращает `false`.
 */
expect object FileSaver {
    /** `true` — файл записан; `false` — пользователь отказался или платформа не поддерживает. */
    fun save(suggestedName: String, bytes: ByteArray): Boolean
}
