package ru.restofleet.console.core.ui

import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.IOException

actual object FileSaver {
    actual fun save(suggestedName: String, bytes: ByteArray): SaveResult {
        val dialog = FileDialog(null as Frame?, "Сохранить файл", FileDialog.SAVE).apply {
            file = suggestedName
            isVisible = true
        }
        val name = dialog.file ?: return SaveResult.CANCELLED
        return write(File(dialog.directory, name), bytes)
    }

    /** Запись без исключений (RV-12): нет прав, каталога или места — [SaveResult.FAILED]. */
    @Suppress("SwallowedException") // исход записи — результат для экрана, причина пользователю не нужна
    internal fun write(file: File, bytes: ByteArray): SaveResult = try {
        file.writeBytes(bytes)
        SaveResult.SAVED
    } catch (e: IOException) {
        SaveResult.FAILED
    } catch (e: SecurityException) {
        SaveResult.FAILED
    }
}
