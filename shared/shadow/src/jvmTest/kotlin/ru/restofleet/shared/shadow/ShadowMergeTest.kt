package ru.restofleet.shared.shadow

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/** Слияние слоёв профиля (реш. 618, 632): объекты — рекурсивно, скаляры и списки — целиком, `null` — удаление. */
class ShadowMergeTest {

    private fun num(v: Int) = ShadowValue.Num(v)
    private fun str(v: String) = ShadowValue.Str(v)
    private fun list(vararg v: ShadowValue) = ShadowValue.List(v.toList())
    private fun obj(vararg f: Pair<String, ShadowValue>) = ShadowValue.Obj(f.toMap())
    private fun doc(vararg f: Pair<String, ShadowValue>) = ShadowDocument(f.toMap())
    private fun layer(vararg f: Pair<String, ShadowValue>, removed: Set<List<String>> = emptySet()) =
        ShadowLayer(doc(*f), removed)

    private val globalLayer = layer(
        "telemetry" to obj("intervalSec" to num(60)),
        "thresholds" to obj("batteryLowPct" to num(20), "tempHighC" to num(45), "fgAbsentMin" to num(10)),
        "watchedApps" to list(str("com.android.chrome")),
        "probes" to list(obj("id" to str("api")), obj("id" to str("kds"))),
    )

    private data class Case(val name: String, val layers: List<ShadowLayer>, val expected: ShadowDocument)

    private val mergeCases: List<Case>
        get() = listOf(
            Case("no layers", emptyList(), ShadowDocument.EMPTY),
            Case("single layer", listOf(layer("a" to num(1))), doc("a" to num(1))),
            Case("upper scalar wins", listOf(layer("a" to num(1)), layer("a" to num(2))), doc("a" to num(2))),
            Case(
                "order matters",
                listOf(layer("a" to num(2)), layer("a" to num(1))),
                doc("a" to num(1)),
            ),
            Case(
                "disjoint keys are united",
                listOf(layer("a" to num(1)), layer("b" to num(2))),
                doc("a" to num(1), "b" to num(2)),
            ),
            Case(
                "nested thresholds merge key by key",
                listOf(globalLayer, layer("thresholds" to obj("tempHighC" to num(50)))),
                doc(
                    "telemetry" to obj("intervalSec" to num(60)),
                    "thresholds" to obj("batteryLowPct" to num(20), "tempHighC" to num(50), "fgAbsentMin" to num(10)),
                    "watchedApps" to list(str("com.android.chrome")),
                    "probes" to list(obj("id" to str("api")), obj("id" to str("kds"))),
                ),
            ),
            Case(
                "probes list is replaced as a whole",
                listOf(
                    layer("probes" to list(obj("id" to str("api")))),
                    layer("probes" to list(obj("id" to str("ref")))),
                ),
                doc("probes" to list(obj("id" to str("ref")))),
            ),
            Case(
                "watchedApps list is replaced as a whole",
                listOf(layer("watchedApps" to list(str("a.b"), str("c.d"))), layer("watchedApps" to list(str("e.f")))),
                doc("watchedApps" to list(str("e.f"))),
            ),
            Case(
                "empty list replaces too",
                listOf(layer("watchedApps" to list(str("a.b"))), layer("watchedApps" to list())),
                doc("watchedApps" to list()),
            ),
            Case(
                "null removes top level key",
                listOf(layer("a" to num(1), "b" to num(2)), layer(removed = setOf(listOf("a")))),
                doc("b" to num(2)),
            ),
            Case(
                "null removes nested key",
                listOf(globalLayer, layer(removed = setOf(listOf("thresholds", "fgAbsentMin")))),
                doc(
                    "telemetry" to obj("intervalSec" to num(60)),
                    "thresholds" to obj("batteryLowPct" to num(20), "tempHighC" to num(45)),
                    "watchedApps" to list(str("com.android.chrome")),
                    "probes" to list(obj("id" to str("api")), obj("id" to str("kds"))),
                ),
            ),
            Case(
                "removed key can be set again by a higher layer",
                listOf(layer("a" to num(1)), layer(removed = setOf(listOf("a"))), layer("a" to num(3))),
                doc("a" to num(3)),
            ),
            Case(
                "removing absent key is a no-op",
                listOf(layer("a" to num(1)), layer(removed = setOf(listOf("x", "y")))),
                doc("a" to num(1)),
            ),
            Case(
                "removal path through a scalar is ignored",
                listOf(layer("a" to num(1)), layer(removed = setOf(listOf("a", "b")))),
                doc("a" to num(1)),
            ),
            Case(
                "object replaces scalar",
                listOf(layer("kiosk" to str("off")), layer("kiosk" to obj("enabled" to ShadowValue.Bool(true)))),
                doc("kiosk" to obj("enabled" to ShadowValue.Bool(true))),
            ),
            Case(
                "scalar replaces object",
                listOf(layer("kiosk" to obj("enabled" to ShadowValue.Bool(true))), layer("kiosk" to str("off"))),
                doc("kiosk" to str("off")),
            ),
            Case(
                "four layers global restaurant role device",
                listOf(
                    layer("telemetry" to obj("intervalSec" to num(60)), "watchedApps" to list(str("g.g"))),
                    layer("telemetry" to obj("intervalSec" to num(30))),
                    layer("watchedApps" to list(str("r.r"))),
                    layer("thresholds" to obj("fgAbsentMin" to num(5))),
                ),
                doc(
                    "telemetry" to obj("intervalSec" to num(30)),
                    "watchedApps" to list(str("r.r")),
                    "thresholds" to obj("fgAbsentMin" to num(5)),
                ),
            ),
        )

    @Test
    fun mergeTable() {
        mergeCases.forEach { case ->
            assertWithMessage(case.name).that(ShadowMerge.merge(case.layers)).isEqualTo(case.expected)
        }
    }

    @Test
    fun diffThenMergeIsIdentityTable() {
        val base = ShadowMerge.merge(listOf(globalLayer))
        val targets = listOf(
            base,
            ShadowDocument.EMPTY,
            doc("a" to num(1)),
            ShadowMerge.merge(listOf(globalLayer, layer("thresholds" to obj("tempHighC" to num(50))))),
            ShadowMerge.merge(listOf(globalLayer, layer(removed = setOf(listOf("thresholds", "batteryLowPct"))))),
            ShadowMerge.merge(listOf(globalLayer, layer("probes" to list()))),
            ShadowMerge.merge(listOf(globalLayer, layer(removed = setOf(listOf("watchedApps"))), layer("x" to num(1)))),
            doc("thresholds" to str("flat")),
            doc("thresholds" to obj()),
        )
        targets.forEachIndexed { i, full ->
            val diff = ShadowMerge.diff(base, full)
            assertWithMessage("target #$i").that(ShadowMerge.merge(base, diff)).isEqualTo(full)
        }
    }

    @Test
    fun diffIsMinimal() {
        val base = ShadowMerge.merge(listOf(globalLayer))
        assertThat(ShadowMerge.diff(base, base).isEmpty).isTrue()

        val changed = ShadowMerge.merge(listOf(globalLayer, layer("thresholds" to obj("tempHighC" to num(50)))))
        assertThat(ShadowMerge.diff(base, changed))
            .isEqualTo(layer("thresholds" to obj("tempHighC" to num(50))))

        val removal = layer(removed = setOf(listOf("thresholds", "fgAbsentMin")))
        val removed = ShadowMerge.merge(listOf(globalLayer, removal))
        assertThat(ShadowMerge.diff(base, removed)).isEqualTo(removal)
    }

    @Test
    fun layerKeysListsTopLevelKeysSetOrRemoved() {
        val l = layer("a" to num(1), "t" to obj("x" to num(1)), removed = setOf(listOf("b"), listOf("t", "y")))
        assertThat(l.keys).containsExactly("a", "b", "t")
        assertThat(ShadowLayer.EMPTY.isEmpty).isTrue()
        assertThat(l.isEmpty).isFalse()
    }
}
