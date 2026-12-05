package ru.restofleet.agent.domain.kiosk

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import ru.restofleet.agent.domain.model.KioskSpec

/** Табличный тест решений киоска (ДМ10.3): желаемый киоск × Device Owner × текущий lock task. */
class KioskPolicyTest {
    private data class Row(
        val desired: KioskSpec?,
        val owner: Boolean,
        val active: Boolean,
        val expected: KioskDecision,
    )

    private val chrome = "com.android.chrome"
    private val url = "https://kitchen.example/station"
    private val on = KioskSpec(enabled = true, pkg = chrome, url = url)
    private val off = KioskSpec(enabled = false, pkg = chrome, url = url)
    private val enter = KioskDecision.Enter(chrome, url)
    private val none = KioskDecision.None
    private val exit = KioskDecision.Exit
    private val needsDo = KioskDecision.Error(KioskPolicy.REQUIRES_DEVICE_OWNER)
    private val badPackage = KioskDecision.Error(KioskPolicy.INVALID_PACKAGE)
    private val badUrl = KioskDecision.Error(KioskPolicy.INVALID_URL)

    private val rows = listOf(
        // не управляется
        Row(null, owner = false, active = false, none),
        Row(null, owner = false, active = true, none),
        Row(null, owner = true, active = false, none),
        Row(null, owner = true, active = true, none),
        // включён
        Row(on, owner = false, active = false, needsDo),
        Row(on, owner = false, active = true, needsDo),
        Row(on, owner = true, active = false, enter),
        Row(on, owner = true, active = true, none),
        // выключен
        Row(off, owner = false, active = false, none),
        Row(off, owner = false, active = true, none),
        Row(off, owner = true, active = false, none),
        Row(off, owner = true, active = true, exit),
        // аргументы
        Row(on.copy(url = null), owner = true, active = false, KioskDecision.Enter(chrome, null)),
        Row(on.copy(pkg = "chrome"), owner = true, active = false, badPackage),
        Row(on.copy(url = "http://kitchen"), owner = true, active = false, badUrl),
        Row(on.copy(pkg = "bad"), owner = false, active = false, needsDo),
        Row(off.copy(pkg = "bad"), owner = true, active = true, exit),
    )

    @Test
    fun decisionsFollowTheTable() {
        rows.forEach { row ->
            assertWithMessage("${row.desired} / owner=${row.owner} / active=${row.active}")
                .that(KioskPolicy.decide(row.desired, row.owner, row.active))
                .isEqualTo(row.expected)
        }
    }

    @Test
    fun tableHasAtLeastTwelveRows() {
        assertWithMessage("rows").that(rows.size).isAtLeast(12)
    }
}
