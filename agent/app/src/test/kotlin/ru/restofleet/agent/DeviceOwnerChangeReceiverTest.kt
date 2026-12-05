package ru.restofleet.agent

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceOwnerChangeReceiverTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun ownerChangeBroadcastTriggersTheRefresh() {
        var changes = 0
        DeviceOwnerChangeReceiver { changes++ }.register(context)

        context.sendBroadcast(Intent(DevicePolicyManager.ACTION_DEVICE_OWNER_CHANGED))
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertThat(changes).isEqualTo(1)
    }

    @Test
    fun otherActionsAreIgnored() {
        var changes = 0
        val receiver = DeviceOwnerChangeReceiver { changes++ }

        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertThat(changes).isEqualTo(0)
    }
}
