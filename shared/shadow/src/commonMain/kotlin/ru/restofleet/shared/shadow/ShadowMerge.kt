package ru.restofleet.shared.shadow

/**
 * Частичный слой профиля параметров (реш. 618): [document] — заданные ключи, [removed] — пути ключей, которые слой
 * удаляет из нижних слоёв (в JSON — явный `null`, `ShadowJson.layerFromJson`). Ключ не может быть одновременно задан
 * и удалён.
 */
data class ShadowLayer(
    val document: ShadowDocument = ShadowDocument.EMPTY,
    val removed: Set<List<String>> = emptySet(),
) {
    val isEmpty: Boolean get() = document.isEmpty && removed.isEmpty()

    /** Ключи корня, которые слой задаёт или удаляет (для `ResolvedDesiredDto.layers[].keys`). */
    val keys: Set<String> get() = document.fields.keys + removed.mapNotNull { it.firstOrNull() }

    companion object {
        val EMPTY = ShadowLayer()
    }
}

/**
 * Слияние слоёв `global ⊕ role ⊕ restaurant ⊕ device` (FR-BE-22, реш. 618, 653 — ресторан главнее роли): объекты
 * сливаются рекурсивно, скаляры и списки (`probes`, `watchedApps`) заменяются верхним слоем целиком, удаление ключа —
 * путь в [ShadowLayer.removed].
 */
object ShadowMerge {

    /** Слои — снизу вверх: последний побеждает. */
    fun merge(layers: List<ShadowLayer>): ShadowDocument = layers.fold(ShadowDocument.EMPTY, ::merge)

    fun merge(base: ShadowDocument, layer: ShadowLayer): ShadowDocument {
        val merged = mergeFields(base.fields, layer.document.fields)
        return ShadowDocument(layer.removed.fold(merged) { fields, path -> remove(fields, path) })
    }

    /** Минимальный слой, который поверх [base] даёт [full]: `merge(base, diff(base, full)) == full`. */
    fun diff(base: ShadowDocument, full: ShadowDocument): ShadowLayer {
        val removed = mutableSetOf<List<String>>()
        val fields = diffFields(base.fields, full.fields, emptyList(), removed)
        return ShadowLayer(ShadowDocument(fields), removed)
    }

    private fun mergeFields(
        lower: Map<String, ShadowValue>,
        upper: Map<String, ShadowValue>,
    ): Map<String, ShadowValue> = lower + upper.mapValues { (key, value) ->
        val below = lower[key]
        if (value is ShadowValue.Obj && below is ShadowValue.Obj) {
            ShadowValue.Obj(mergeFields(below.fields, value.fields))
        } else {
            value
        }
    }

    /** Путь через не-объект или к отсутствующему ключу — без изменений. */
    private fun remove(fields: Map<String, ShadowValue>, path: List<String>): Map<String, ShadowValue> {
        val head = path.first()
        val child = fields[head] as? ShadowValue.Obj
        return when {
            path.size == 1 -> fields - head
            child == null -> fields
            else -> fields + (head to ShadowValue.Obj(remove(child.fields, path.drop(1))))
        }
    }

    private fun diffFields(
        base: Map<String, ShadowValue>,
        full: Map<String, ShadowValue>,
        prefix: List<String>,
        removed: MutableSet<List<String>>,
    ): Map<String, ShadowValue> {
        (base.keys - full.keys).forEach { removed += prefix + it }
        return buildMap {
            full.forEach { (key, value) ->
                val was = base[key]
                when {
                    was == value -> Unit
                    was is ShadowValue.Obj && value is ShadowValue.Obj -> {
                        val nested = diffFields(was.fields, value.fields, prefix + key, removed)
                        if (nested.isNotEmpty()) put(key, ShadowValue.Obj(nested))
                    }
                    else -> put(key, value)
                }
            }
        }
    }
}
