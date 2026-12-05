package ru.restofleet.console.core.ui

actual object FileSaver {
    @Suppress("UNUSED_PARAMETER")
    actual fun save(suggestedName: String, bytes: ByteArray): SaveResult = SaveResult.UNSUPPORTED
}
