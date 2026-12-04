package ru.restofleet.console.core.ui

import java.awt.FileDialog
import java.awt.Frame
import java.io.File

actual object FileSaver {
    actual fun save(suggestedName: String, bytes: ByteArray): Boolean {
        val dialog = FileDialog(null as Frame?, "Сохранить файл", FileDialog.SAVE).apply {
            file = suggestedName
            isVisible = true
        }
        val name = dialog.file
        return if (name == null) {
            false
        } else {
            File(dialog.directory, name).writeBytes(bytes)
            true
        }
    }
}
