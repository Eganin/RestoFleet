package ru.restofleet.console.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.restofleet.console.core.designsystem.RfSpacing
import ru.restofleet.console.core.designsystem.RfTheme

/**
 * Строка тепловой карты: [cells] — индексы палитры по корзинам времени, [bands] — доли ширины строки `[0, 1]`,
 * закрашенные полосой инцидента.
 */
class HeatmapRow(val label: String, val cells: List<Int>, val bands: List<ClosedFloatingPointRange<Double>> = emptyList())

/** Попадание нажатия в ячейку: чистая функция, чтобы раскладку можно было проверить без экрана. */
object HeatmapGeometry {
    /** `(строка, колонка)` ячейки под точкой `(x, y)` или `null`, если точка вне сетки. */
    fun cellAt(x: Float, y: Float, width: Float, rowHeight: Float, rows: Int, columns: Int): Pair<Int, Int>? {
        val gridOk = rows > 0 && columns > 0
        val sizeOk = width > 0f && rowHeight > 0f
        val inside = x >= 0f && y >= 0f && x < width && y < rowHeight * rows
        return if (gridOk && sizeOk && inside) {
            (y / rowHeight).toInt() to (x / (width / columns)).toInt().coerceAtMost(columns - 1)
        } else {
            null
        }
    }

    /** Какие подписи колонок показывать, чтобы они не слипались: каждая `step`-я, начиная с первой. */
    fun labelStep(columns: Int, maxLabels: Int): Int =
        if (columns <= maxLabels || maxLabels <= 0) 1 else (columns + maxLabels - 1) / maxLabels

    /**
     * Показываемые подписи и их ширина в колонках: `(индекс подписи, сколько колонок она занимает)`. Подпись занимает
     * весь свой шаг, а не одну ячейку — иначе на 24 колонках «06» обрезалось до «0» (V-5 ДМ17).
     */
    fun labelSpans(columns: Int, step: Int): List<Pair<Int, Int>> =
        (0 until columns step step.coerceAtLeast(1)).map { it to minOf(step.coerceAtLeast(1), columns - it) }
}

private val ROW_HEIGHT = 28.dp
private val LABEL_WIDTH = 160.dp
private const val MAX_COLUMN_LABELS = 8

/**
 * Тепловая карта «строки × время» на Canvas (FR-CN-11). Цвет ячейки — `palette[cells[i]]` (палитру даёт фича из
 * токенов дизайн-системы), выбранная ячейка обводится, полосы инцидентов — тонкая линия под ячейками строки.
 */
@Composable
fun Heatmap(
    rows: List<HeatmapRow>,
    palette: List<Color>,
    columnLabels: List<String>,
    selected: Pair<Int, Int>?,
    onCell: (row: Int, column: Int) -> Unit,
    modifier: Modifier = Modifier,
    bandColor: Color = RfTheme.colors.crit,
) {
    val colors = RfTheme.colors
    val columns = rows.maxOfOrNull { it.cells.size } ?: 0
    val step = HeatmapGeometry.labelStep(columnLabels.size, MAX_COLUMN_LABELS)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(LABEL_WIDTH))
            Row(Modifier.weight(1f)) {
                HeatmapGeometry.labelSpans(columnLabels.size, step).forEach { (i, span) ->
                    Box(Modifier.weight(span.toFloat())) {
                        Text(
                            columnLabels[i], color = colors.muted, fontSize = 11.sp, maxLines = 1,
                            overflow = TextOverflow.Clip,
                        )
                    }
                }
            }
        }
        // Без своей вертикальной прокрутки: карту кладут в прокручиваемый экран, высота строк фиксирована (V-1 ДМ17)
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.width(LABEL_WIDTH)) {
                rows.forEach { row ->
                    Box(Modifier.height(ROW_HEIGHT).padding(end = RfSpacing.S), contentAlignment = Alignment.CenterStart) {
                        Text(row.label, color = colors.fg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Canvas(
                Modifier.weight(1f).height(ROW_HEIGHT * rows.size).pointerInput(rows.size, columns) {
                    detectTapGestures { offset ->
                        HeatmapGeometry.cellAt(offset.x, offset.y, size.width.toFloat(), ROW_HEIGHT.toPx(), rows.size, columns)
                            ?.let { (r, c) -> onCell(r, c) }
                    }
                },
            ) {
                val rowPx = ROW_HEIGHT.toPx()
                val cellWidth = if (columns == 0) 0f else size.width / columns
                val gap = 1.dp.toPx()
                rows.forEachIndexed { r, row ->
                    row.cells.forEachIndexed { c, level ->
                        drawRect(
                            palette.getOrElse(level) { Color.Gray },
                            topLeft = Offset(c * cellWidth + gap, r * rowPx + gap),
                            size = Size((cellWidth - 2 * gap).coerceAtLeast(0f), rowPx - 2 * gap),
                        )
                    }
                    row.bands.forEach { band ->
                        drawRect(
                            bandColor,
                            topLeft = Offset((band.start * size.width).toFloat(), (r + 1) * rowPx - BAND_HEIGHT.toPx()),
                            size = Size(((band.endInclusive - band.start) * size.width).toFloat().coerceAtLeast(1f), BAND_HEIGHT.toPx()),
                        )
                    }
                }
                selected?.let { (r, c) ->
                    drawRect(
                        colors.fg,
                        topLeft = Offset(c * cellWidth, r * rowPx),
                        size = Size(cellWidth, rowPx),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            }
        }
    }
}

private val BAND_HEIGHT = 3.dp
