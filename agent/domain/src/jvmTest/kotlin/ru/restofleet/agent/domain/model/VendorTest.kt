package ru.restofleet.agent.domain.model

import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class VendorTest {
    @Test
    fun manufacturerSelectsTheInstruction() {
        val cases = mapOf(
            "Xiaomi" to Vendor.XIAOMI, "XIAOMI" to Vendor.XIAOMI, "Redmi" to Vendor.XIAOMI, "POCO" to Vendor.XIAOMI,
            "samsung" to Vendor.SAMSUNG, " Samsung " to Vendor.SAMSUNG,
            "HUAWEI" to Vendor.HUAWEI, "HONOR" to Vendor.HUAWEI,
            "Google" to Vendor.OTHER, "Lenovo" to Vendor.OTHER, "" to Vendor.OTHER, null to Vendor.OTHER,
        )
        cases.forEach { (manufacturer, vendor) ->
            assertWithMessage("$manufacturer").that(Vendor.of(manufacturer)).isEqualTo(vendor)
        }
    }
}
