package ru.restofleet.console.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color

/** Матрица QR: `true` — тёмный модуль. Без запасной (тихой) зоны — её добавляет отрисовка. */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    init {
        require(modules.size == size * size) { "matrix must be square" }
    }

    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

/** Кодирование QR (ZXing, `androidMain` и `jvmMain`; реш. 624). Нагрузка — секрет: в журнал не пишется. */
expect object QrEncoder {
    fun encode(text: String): QrMatrix
}

private const val QUIET_ZONE = 4

/**
 * QR на Canvas (FR-CN-09). Чёрное на белом независимо от темы: сканеру нужен контраст, а не палитра. Нагрузка
 * кодируется один раз на значение; тихая зона — 4 модуля по стандарту.
 */
@Composable
fun QrCode(payload: String, modifier: Modifier = Modifier) {
    val matrix = remember(payload) { QrEncoder.encode(payload) }
    Canvas(modifier.aspectRatio(1f)) {
        drawRect(Color.White)
        val cell = size.minDimension / (matrix.size + 2 * QUIET_ZONE)
        for (y in 0 until matrix.size) {
            for (x in 0 until matrix.size) {
                if (matrix[x, y]) {
                    drawRect(
                        Color.Black,
                        topLeft = Offset((x + QUIET_ZONE) * cell, (y + QUIET_ZONE) * cell),
                        size = Size(cell, cell),
                    )
                }
            }
        }
    }
}
