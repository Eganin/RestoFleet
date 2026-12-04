# Поток C — агент, симулятор 10 000, VPS-профиль (этап Д)

Исполнитель — поток C (реш. 609), worktree `../RestoFleet-wt-agent`, ветка `stage/3-diploma-agent` (от коммита ДМ1 `6f1d4e9`). План — `docs/superpowers/plans/2026-11-23-diploma.md`, вехи ДМ10–ДМ13. Решения потока — `decisions.md`, раздел «Поток C» (700–729).

## Прогресс

Раздел ведётся по ходу работы, чтобы после обрыва API можно было продолжить с последнего пункта.

- 05.12 — старт потока: worktree чистый (кроме чужого `AGENTS.md`), коммитов потока нет, ДМ3 в `stage/3-diploma` ещё нет. Начата ДМ10.
- 05.12 — ДМ10 в рабочей копии: `unlock_task`, `DeviceOwnerCommandsTest` (48 строк), `KioskPolicy` (17 строк), `ApplyDevicePolicy`, рабочие часы (`WorkingHours`, `LocalTimeSource`), `RefreshDeviceOwnerMode`, broadcast ресторана; модульные тесты агента зелёные. Rulings 700–704. Гейт №1 — rc=1 (detekt: сложность/длина строк; Konsist: у use case `ApplyDesiredShadow` второй публичный метод → вынесен `ReapplyDevicePolicy`); гейт №2 — rc=0 (172 с). Коммит ДМ10.

**Последний зелёный коммит:** ДМ10 `feat(agent): device owner commands, AG-52 shadow and restaurant broadcast`. **Текущий шаг:** ДМ11. **Дальше:** ДМ11 → ДМ12 → ДМ13. **Известные проблемы:** —

## ДМ10. Device Owner, тень AG-52, групповые команды

| Пункт | Что сделано | Где |
|---|---|---|
| 10.1 | `Command.UnlockTask` (`unlock_task`), `DeviceAdmin.stopLockTask()` / `setLockTaskPackages()`; `Capabilities.check` — `requires_device_owner` вне DO; `DpmDeviceAdmin`: выход из киоска через очистку и восстановление allowlist (реш. 702), `startLockTask` дополняет allowlist; исключение `PLANNED_IN_DM10` в `CommandMapperTest` снято | `agent/domain/.../command`, `port/DeviceAdmin.kt`, `agent/data/.../deviceadmin/DpmDeviceAdmin.kt` |
| 10.2 | `RefreshDeviceOwnerMode`: при старте `SessionRuntime` и по `ACTION_DEVICE_OWNER_CHANGED` (`DeviceOwnerChangeReceiver` на время жизни сервиса); на переходе в DO — однократная самовыдача и политики сохранённой тени. Экран статуса режим уже показывал (`AgentStatus.mode`) | `usecase/RefreshDeviceOwnerMode.kt`, `agent/app/.../DeviceOwnerChangeReceiver.kt` (реш. 704) |
| 10.3 | `DesiredShadow` + `workHours`/`timezone`/`kiosk`/`allowedApps` (маппер, эхо в `reported`, файл тени); `KioskPolicy` (таблица), `ApplyDevicePolicy` (allowlist, киоск, пояс), `ApplyDesiredShadow` применяет политики и для той же версии (киоск после перезагрузки), `reapplyStored()` без связи; рабочие часы гасят `fg_absent` (`ForegroundTracker.trackAbsence`, `WorkingHours`, `JavaTimeLocalTimeSource`) | `kiosk/KioskPolicy.kt`, `usecase/ApplyDevicePolicy.kt`, `schedule/WorkingHours.kt` (реш. 701, 703) |
| 10.4 | Подписка на `rf/v1/rest/<restaurantId>/broadcast` отдельным SUBSCRIBE (отказ — только лог), фильтр ролей, `toRequest(deviceId)` → общий поток команд (идемпотентность, ответ в свой `cmd/res`) | `TopicRouter`, `IncomingRouter`, `MqttBrokerSession` (реш. 700) |

**Тесты (TDD):** `DeviceOwnerCommandsTest` (48 строк: 8 команд × 2 режима × 3 состояния киоска, строки S9), `KioskPolicyTest` (17 строк), `ApplyDevicePolicyTest`, `ApplyDesiredShadowDevicePolicyTest`, `RefreshDeviceOwnerModeTest`, `WorkingHoursTest`, `ForegroundTrackerTest` (+4), `EvaluateThresholdsTest` (+1), `BroadcastCommandsTest` (8), `JavaTimeLocalTimeSourceTest`, `DpmDeviceAdminTest` (+5), `ShadowMapperTest`/`JsonPayloadEncoderTest`/`FileShadowStoreTest` (поля Д), `SessionRuntimeTest` (+2), `DeviceOwnerChangeReceiverTest`.

**Метрики:** гейт №2 rc=0; тестов агента (все модули, debug+release) — 1 478, упавших 0; `koverVerifyCi` зелёный (domain ≥ 90 %, data ≥ 90 %).

**Не проверено (валидация ДМ17):** выход из киоска очисткой allowlist и вход/восстановление киоска на `rf-api36-do`; broadcast на живом брокере — после ДМ3 (до неё DynSec отклоняет подписку, это ожидаемо).

