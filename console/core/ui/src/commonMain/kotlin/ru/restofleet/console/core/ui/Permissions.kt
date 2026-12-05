package ru.restofleet.console.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import ru.restofleet.console.core.common.Access
import ru.restofleet.console.core.common.PermissionGate

/**
 * Права текущего пользователя для экранов (реш. 671): права — свойство сессии, а не состояние экрана, поэтому
 * корень кладёт их в composition, а кнопки и разделы скрываются через [can]/[access]. Значение по умолчанию —
 * «всё запрещено» (deny by default). Решает всё равно сервер (403); здесь — только видимость.
 */
val LocalPermissions = staticCompositionLocalOf { PermissionGate.NONE }

@Composable
@ReadOnlyComposable
fun can(code: String): Boolean = LocalPermissions.current.has(code)

@Composable
@ReadOnlyComposable
fun access(read: String?, write: String? = read): Access = LocalPermissions.current.access(read, write)
