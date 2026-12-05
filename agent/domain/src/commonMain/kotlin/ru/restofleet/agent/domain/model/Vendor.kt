package ru.restofleet.agent.domain.model

/**
 * Производитель для инструкций мастера (AG-04, ДМ12.4): «автозапуск» и «без ограничений батареи» у оболочек
 * Xiaomi (MIUI/HyperOS), Samsung (One UI) и Huawei (EMUI) называются и лежат по-разному; остальные — общая инструкция.
 * Тексты шагов — в presentation; пути меню не выдумываются, формулировки общие.
 */
enum class Vendor {
    XIAOMI, SAMSUNG, HUAWEI, OTHER;

    companion object {
        /** По `Build.MANUFACTURER` без учёта регистра; Redmi и POCO — Xiaomi, Honor — Huawei (общая EMUI/MagicOS). */
        fun of(manufacturer: String?): Vendor = when (manufacturer?.trim()?.lowercase()) {
            "xiaomi", "redmi", "poco" -> XIAOMI
            "samsung" -> SAMSUNG
            "huawei", "honor" -> HUAWEI
            else -> OTHER
        }
    }
}
