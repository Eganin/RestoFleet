package ru.restofleet.console.core.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Значение `ClipDescription.EXTRA_IS_SENSITIVE` (API 33); на старых системах дополнение просто игнорируется. */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

@Composable
actual fun rememberSensitiveCopy(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text: String ->
            val clip = ClipData.newPlainText("code", text).apply {
                description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
            }
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        }
    }
}
