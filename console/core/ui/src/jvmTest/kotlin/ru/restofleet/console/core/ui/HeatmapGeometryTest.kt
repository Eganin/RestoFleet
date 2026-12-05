package ru.restofleet.console.core.ui

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HeatmapGeometryTest {
    @Test
    fun `cell at table`() {
        // сетка 4 строки × 5 колонок, ширина 100, высота строки 20
        fun cell(x: Float, y: Float) = HeatmapGeometry.cellAt(x, y, 100f, 20f, 4, 5)
        assertThat(cell(0f, 0f)).isEqualTo(0 to 0)
        assertThat(cell(19.9f, 19.9f)).isEqualTo(0 to 0)
        assertThat(cell(20f, 20f)).isEqualTo(1 to 1)
        assertThat(cell(99.9f, 79.9f)).isEqualTo(3 to 4)
        assertThat(cell(50f, 41f)).isEqualTo(2 to 2)
        assertThat(cell(100f, 10f)).isNull()
        assertThat(cell(-1f, 10f)).isNull()
        assertThat(cell(10f, -1f)).isNull()
        assertThat(cell(10f, 80f)).isNull()
    }

    @Test
    fun `a shown column label spans its whole step so it is not clipped to one narrow cell`() {
        // V-5 ДМ17 (реш. 800): 24 часа, каждая 3-я подпись — в ячейке шириной 1/24 «06» обрезалось до «0»
        assertThat(HeatmapGeometry.labelSpans(24, 3)).isEqualTo(List(8) { (it * 3) to 3 })
        assertThat(HeatmapGeometry.labelSpans(25, 4).last()).isEqualTo(24 to 1)
        assertThat(HeatmapGeometry.labelSpans(5, 1)).isEqualTo(List(5) { it to 1 })
        assertThat(HeatmapGeometry.labelSpans(0, 1)).isEmpty()
    }

    @Test
    fun `an empty or degenerate grid has no cells`() {
        assertThat(HeatmapGeometry.cellAt(1f, 1f, 100f, 20f, 0, 5)).isNull()
        assertThat(HeatmapGeometry.cellAt(1f, 1f, 100f, 20f, 3, 0)).isNull()
        assertThat(HeatmapGeometry.cellAt(1f, 1f, 0f, 20f, 3, 5)).isNull()
        assertThat(HeatmapGeometry.cellAt(1f, 1f, 100f, 0f, 3, 5)).isNull()
    }

    @Test
    fun `label step keeps at most the requested number of labels`() {
        assertThat(HeatmapGeometry.labelStep(24, 8)).isEqualTo(3)
        assertThat(HeatmapGeometry.labelStep(8, 8)).isEqualTo(1)
        assertThat(HeatmapGeometry.labelStep(30, 8)).isEqualTo(4)
        assertThat(HeatmapGeometry.labelStep(10, 0)).isEqualTo(1)
        assertThat(HeatmapGeometry.labelStep(0, 8)).isEqualTo(1)
    }

    @Test
    fun `row keeps cells and bands`() {
        val row = HeatmapRow("Сокол", listOf(0, 1, 4), listOf(0.1..0.2))
        assertThat(row.cells).containsExactly(0, 1, 4).inOrder()
        assertThat(row.bands).hasSize(1)
        assertThat(HeatmapRow("x", emptyList()).bands).isEmpty()
    }
}
