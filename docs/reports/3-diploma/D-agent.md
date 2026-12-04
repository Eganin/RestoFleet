# Поток C — агент, симулятор 10 000, VPS-профиль (этап Д)

Исполнитель — поток C (реш. 609), worktree `../RestoFleet-wt-agent`, ветка `stage/3-diploma-agent` (от коммита ДМ1 `6f1d4e9`). План — `docs/superpowers/plans/2026-11-23-diploma.md`, вехи ДМ10–ДМ13. Решения потока — `decisions.md`, раздел «Поток C» (700–729).

## Прогресс

Раздел ведётся по ходу работы, чтобы после обрыва API можно было продолжить с последнего пункта.

- 05.12 — старт потока: worktree чистый (кроме чужого `AGENTS.md`), коммитов потока нет, ДМ3 в `stage/3-diploma` ещё нет. Начата ДМ10.
- 05.12 — ДМ10 в рабочей копии: `unlock_task`, `DeviceOwnerCommandsTest` (48 строк), `KioskPolicy` (17 строк), `ApplyDevicePolicy`, рабочие часы (`WorkingHours`, `LocalTimeSource`), `RefreshDeviceOwnerMode`, broadcast ресторана; модульные тесты агента зелёные. Rulings 700–704. Гейт №1 — rc=1 (detekt: сложность/длина строк; Konsist: у use case `ApplyDesiredShadow` второй публичный метод → вынесен `ReapplyDevicePolicy`); гейт №2 — rc=0 (172 с). Коммит ДМ10 `a189997`.
- 05.12 — ДМ11 в рабочей копии: спайк 11.0 удался (`KeystoreClientKeyTest` — живое рукопожатие с `requireClientAuth`), CSR без BouncyCastle, два слота ключа, учётка v4, выбор листенера, продление, QR (CameraX + ZXing, `DEV_PROVISION_QR`), CA флота и `staging` с R8 (сборка зелёная). Rulings 705–709. CameraX 1.5.3, ZXing 3.5.4, BouncyCastle 1.87 (test) резолвятся. Гейт ДМ11 №1 — rc=1 (Konsist: `RenewalOutcome` в пакете `usecase` → перенесён в `certificate`), №2 — rc=0 (243 с). Коммит ДМ11 `9791233`.
- 05.12 — ДМ12: AG-77 (`TelemetryCompactor`, `Outbox.replace`, свёртка с `aggregated`), AG-46 (переподписка ресивера пакетов, версии из тени), AG-36 (`RoutingProbeExecutor`, цели `gateway`), AG-04 (инструкции по `Vendor`), SSID/освещённость/температуры/`motion`. Rulings 710–714. Гейт ДМ12 №1 — rc=0 (243 с). Коммит ДМ12.

**Последний зелёный коммит:** ДМ12 `feat(agent): buffer compaction, sensors, gateway probes and vendor guide`. **Текущий шаг:** ДМ13 (ДМ3 в `stage/3-diploma` ещё нет — сначала независимая часть). **Дальше:** ДМ11 → ДМ12 → ДМ13. **Известные проблемы:** —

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

## ДМ11. QR-регистрация, mTLS, CA флота

| Пункт | Что сделано | Где |
|---|---|---|
| 11.0 | Спайк: свой `X509ExtendedKeyManager` в `KeyManagerFactory` → TLS с клиентским сертификатом проходит (MockWebServer `requireClientAuth`, программный `KeyStore`); HiveMQ получает фабрику через `MqttClientSslConfig.keyManagerFactory` | `agent/data/.../mtls/ClientKeyManagers.kt`, `KeystoreClientKeyTest` (реш. 705) |
| 11.1 | Мастер: «Сканировать QR» → экран CameraX + `QrAnalyzer` → `QrFrameDecoder` (ZXing) → `ProvisionFromQr` (`ProtocolQrParser` = `ProvisioningQr.parse`) → `Provision`; ошибки `InvalidQr` у поля; `CAMERA` только на экране сканера; debug `DEV_PROVISION_QR` | `presentation/.../setup/scan`, `data/.../provisioning/QrFrameDecoder.kt`, `usecase/ProvisionFromQr.kt` (реш. 707) |
| 11.2 | `ClientKeySource` → `KeystoreClientKey` (AndroidKeyStore, EC P-256, слоты A/B); `CsrBuilder` (DER PKCS#10); `Provision` шлёт CSR и сохраняет сертификат, mTLS-листенер, слот и адрес API (`CredentialCodec` v4); `MqttSessionConfigFactory` выбирает листенер (сертификат действует и ключ годен → mTLS + пароль, иначе пароль); `RenewCertificate` (< 1/3 срока, Basic, не чаще суток) из `WatchdogWorker` | `mtls/*`, `usecase/RenewCertificate.kt`, `certificate/CertificateRenewalPolicy.kt` (реш. 705, 708) |
| 11.3 | `-Prf.fleetCaPath` → `raw/fleet_ca` в release (без свойства — как раньше, `ca_missing`); тип сборки `staging` (R8, `debuggable false`, debug-подпись, CA флота = CA стенда, провижининг доверяет ему), `verifyStagingNoDebugSurface` | `agent/app/build.gradle.kts`, `proguard-rules.pro`, `src/release/.../StandCaSource.kt` (реш. 706) |

**Тесты (TDD):** `CsrBuilderTest` (BouncyCastle: подпись, CN, ключ, длинная форма), `KeystoreClientKeyTest` (слоты, рукопожатие mTLS, чужой ключ, битая цепочка), `CsrFixtureTest`, `CertificateRenewalPolicyTest` (10 строк «срок → действие»), `RenewCertificateTest`, `ProvisionMtlsTest` (CSR, слоты, откат на пароль, QR), `MtlsListenerTest` (таблица выбора листенера + сессия), `OkHttpProvisioningApiTest` (+4: CSR, сертификат, продление, отказы), `CredentialCodecTest` (+2: v4), `QrAnalyzerTest`, `SetupViewModelTest` (+4: сканер), `SetupUiStateMapperTest` (+4 кода QR), `DevConfigReceiverTest` (+2), `WatchdogWorkerTest`.

**Заявка A (реш. 709):** фикстура `agent/data/src/test/resources/fixtures/csr-p256-agent.pem` (собрана `CsrBuilder`; `openssl req -verify` — OK) → `docs/protocol/fixtures/csr-p256.pem` и тест `BouncyCastleCertificateAuthority` в ДМ3.

**Метрики:** гейт №2 rc=0; тестов агента — 1524, упавших 0; `koverVerifyCi` зелёный; `assembleStaging` (R8) и `verifyStagingNoDebugSurface` зелёные.

**Не проверено (ДМ17):** AndroidKeyStore → HiveMQ на устройстве (нужен ДМ3: выпуск сертификата и листенер 8884); сканирование камерой (эмулятор — только `DEV_PROVISION_QR`); staging в рантайме (R8: HiveMQ/Netty сохранены целиком).

## ДМ12. Телеметрия, события, буфер, мастер

Порядок — обратный порядку отбрасывания разд. 8.

| Пункт | Что сделано | Где |
|---|---|---|
| 12.1 AG-77 | Порядок досылки (события, `reported`, итоги команд, статус → пробы → телеметрия) — табличный тест `RoomOutbox`; `TelemetryCompactor`: буфер > 80 % → часовые свёртки на месте самой старой записи (`Outbox.replace`, одна транзакция Room), текущий час и не-телеметрия не трогаются; `JsonTelemetryAggregator` (средние + `aggregated`, `samples`) | `usecase/TelemetryCompactor.kt`, `outbox/JsonTelemetryAggregator.kt`, `RoomOutbox.replace` (реш. 710) |
| 12.2 AG-46 | `EventPump` переподписывает ресивер пакетов при смене «статический ∪ `desired.watchedApps`»; версии в телеметрии — тот же список на каждом тике | `EventPump`, `TelemetryTick`, `LifecycleModule` (реш. 712) |
| 12.3 AG-36 | `ProbeTarget.kind`; цели `gateway` в тени, файле тени, `reported`; `RoutingProbeExecutor` → `GatewayProbe` (EPERM → `local_network_denied`) | `model/Probe.kt`, `probes/RoutingProbeExecutor.kt` (реш. 713) |
| 12.4 AG-04 | `Vendor.of(Build.MANUFACTURER)` → шаги «автозапуск/батарея» и примечание в мастере, кнопки «Сведения о приложении» (`SettingsTarget.APP_DETAILS`) и «Оптимизация батареи» | `model/Vendor.kt`, `SetupUiStateMapper.vendorSteps` (реш. 714) |
| 12.5 | SSID (Wi-Fi + геолокация), освещённость, температуры под DO — необязательные поля телеметрии; `motion` через `PublishMotion` (≤ 1 раз в 5 мин на вид) | `AndroidTelemetrySource`, `TelemetryMapper`, `usecase/PublishMotion.kt` (реш. 711) |

**Тесты:** `TelemetryCompactorTest`, `JsonTelemetryAggregatorTest`, `RoomOutboxTest` (+2: таблица порядка, замена на месте), `PublishTelemetryAndEventTest` (+1), `EventPumpTest` (+2), `RoutingProbeExecutorTest`, `VendorTest`, `PublishMotionTest` (таблица частоты), `CollectTelemetryOptionalTest`, `AndroidTelemetrySourceTest` (+2), `TelemetryMapperTest` (фикстура `telemetry-diploma-sensors`), `EventMapperTest` (фикстура `event-motion`), `ShadowMapperTest`/`JsonPayloadEncoderTest`/`FileShadowStoreTest` (цель `gateway`), `SetupUiStateMapperTest` (+1), `SettingsIntentsTest`.

**Метрики:** гейт rc=0; тестов агента — 1551; `koverVerifyCi` зелёный — правила модулей агента: domain ≥ 90 %, data ≥ 90 % (выше порога приёмки 80 %).

**Не проверено (ДМ17):** датчики и `motion` на устройстве (эмулятор — заглушки), расход батареи акселерометром; SSID на реальном Wi-Fi; свёртка буфера при длинном офлайне.

