package ru.restofleet.agent.presentation.setup.viewmodel.mapper

import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.agent.domain.model.Vendor
import ru.restofleet.agent.presentation.R
import ru.restofleet.agent.presentation.common.StringSpec
import ru.restofleet.agent.presentation.common.permissionRows
import ru.restofleet.agent.presentation.common.toRows
import ru.restofleet.agent.presentation.setup.viewmodel.SetupUiState
import ru.restofleet.agent.presentation.setup.viewmodel.model.SetupSession
import ru.restofleet.agent.presentation.setup.viewmodel.model.SetupStep
import ru.restofleet.agent.presentation.setup.viewmodel.model.canSubmit

/** Сессия мастера → UI: заголовок шага, строки разрешений, текст ошибки регистрации, итог без пароля. */
class SetupUiStateMapper {
    fun map(session: SetupSession): SetupUiState = SetupUiState(
        step = session.step,
        stepTitle = StringSpec(
            when (session.step) {
                SetupStep.PERMISSIONS -> R.string.setup_step_permissions
                SetupStep.REGISTRATION -> R.string.setup_step_registration
                SetupStep.DONE -> R.string.setup_step_done
            },
        ),
        permissions = permissionRows(session.granted),
        baseUrl = session.baseUrl,
        code = session.code,
        canSubmit = session.canSubmit,
        isSubmitting = session.isSubmitting,
        error = session.error?.toStringSpec(),
        result = session.registration?.toRows().orEmpty(),
        labAvailable = session.labAvailable,
        scanning = session.scanning,
        vendorSteps = vendorSteps(session.vendor),
    )
}

/** Инструкция мастера по производителю (AG-04, ДМ12.4): общие формулировки без выдуманных путей меню. */
internal fun vendorSteps(vendor: Vendor): List<StringSpec> = when (vendor) {
    Vendor.XIAOMI -> listOf(R.string.setup_vendor_xiaomi_autostart, R.string.setup_vendor_xiaomi_battery)
    Vendor.SAMSUNG -> listOf(R.string.setup_vendor_samsung_battery, R.string.setup_vendor_samsung_sleep)
    Vendor.HUAWEI -> listOf(R.string.setup_vendor_huawei_launch, R.string.setup_vendor_huawei_battery)
    Vendor.OTHER -> listOf(R.string.setup_vendor_other_background, R.string.setup_vendor_other_battery)
}.map { StringSpec(it) } + StringSpec(R.string.setup_vendor_note)

/** Отказ регистрации → текст для пользователя; введённые значения в текст не попадают. */
@Suppress("CyclomaticComplexMethod") // таблица «класс ошибки → строка»: исчерпывающий when проверяет компилятор
internal fun ProvisionError.toStringSpec(): StringSpec = when (this) {
    ProvisionError.InvalidBaseUrl -> StringSpec(R.string.setup_error_invalid_base_url)
    ProvisionError.EmptyCode -> StringSpec(R.string.setup_error_empty_code)
    ProvisionError.CodeInvalid -> StringSpec(R.string.setup_error_code_invalid)
    ProvisionError.CodeUsed -> StringSpec(R.string.setup_error_code_used)
    ProvisionError.CodeExpired -> StringSpec(R.string.setup_error_code_expired)
    is ProvisionError.RateLimited -> retryAfterSec?.let {
        StringSpec(R.string.setup_error_rate_limited_after, listOf(it.toString()))
    } ?: StringSpec(R.string.setup_error_rate_limited)
    ProvisionError.ServerUnavailable -> StringSpec(R.string.setup_error_server_unavailable)
    is ProvisionError.Rejected -> StringSpec(R.string.setup_error_rejected, listOf(reason))
    ProvisionError.NoNetwork -> StringSpec(R.string.setup_error_no_network)
    ProvisionError.Timeout -> StringSpec(R.string.setup_error_timeout)
    ProvisionError.Tls -> StringSpec(R.string.setup_error_tls)
    ProvisionError.CaMissing -> StringSpec(R.string.setup_error_ca_missing)
    ProvisionError.InvalidResponse -> StringSpec(R.string.setup_error_invalid_response)
    ProvisionError.StorageFailed -> StringSpec(R.string.setup_error_storage)
    is ProvisionError.Failed -> StringSpec(R.string.setup_error_failed, listOf(cause))
    is ProvisionError.InvalidQr -> StringSpec(
        when (reason) {
            QR_API_NOT_HTTPS -> R.string.setup_error_qr_not_https
            QR_INVALID_CODE -> R.string.setup_error_qr_code
            QR_UNSUPPORTED_VERSION -> R.string.setup_error_qr_version
            else -> R.string.setup_error_invalid_qr
        },
    )
}

/** Коды разбора QR (`ProvisioningQr` протокола; presentation протокол не импортирует). */
private const val QR_API_NOT_HTTPS = "api_not_https"
private const val QR_INVALID_CODE = "invalid_code"
private const val QR_UNSUPPORTED_VERSION = "unsupported_version"
