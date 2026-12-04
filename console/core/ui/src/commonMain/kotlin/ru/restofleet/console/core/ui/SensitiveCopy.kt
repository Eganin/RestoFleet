package ru.restofleet.console.core.ui

import androidx.compose.runtime.Composable

/**
 * Копирование секрета (код регистрации) в буфер обмена. На Android помечает запись `EXTRA_IS_SENSITIVE`: система
 * не показывает её в предпросмотре буфера (RV-12 из П); на Desktop — обычная запись.
 */
@Composable
expect fun rememberSensitiveCopy(): (String) -> Unit
