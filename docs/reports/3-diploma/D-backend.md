# Поток A — контракт, бэкенд, брокер (этап Д)

Исполнитель — поток A (реш. 609), основная рабочая копия, ветка `stage/3-diploma`. План — `docs/superpowers/plans/2026-11-23-diploma.md`, вехи ДМ1–ДМ5. Решения потока — `decisions.md`, раздел «Поток A» (630–669).

## Прогресс

Раздел ведётся по ходу работы, чтобы после обрыва API можно было продолжить с последнего пункта.

- 05.12 — прошлый запуск потока упал на 503 без коммитов; рабочая копия чистая (кроме чужого `AGENTS.md`), ДМ1 начата заново.
- 05.12 — 1.0 спайк mTLS + DynSec (≈ 3 мин работы, `/tmp/rf-mtls-spike`, вне git): вариант 2 «сертификат + пароль DynSec» (реш. 630).
- 05.12 — 1.1–1.5 в рабочей копии: `shared:shadow` (`WorkSchedule`, `ShadowMerge`/`ShadowLayer`, `ProbeTypes`), `shared:protocol` (MQTT и REST DTO Д, `ProvisioningQr`, пути), 34 новых фикстуры, `openapi.yaml` 2.0.0-diploma (21 операция `x-planned`), toml, Konsist. Модульные тесты и detekt зелёные. Rulings 630–640.
- 05.12 — гейт ДМ1 №1 — rc=1 (4 мин 54 с): `CommandMapperTest` агента (`unlock_task` ещё не известен агенту → исключение до ДМ10) и нестабильный `AlertsRepositoryTest` консоли (повтор зелёный). Реш. 641. Гейт №2 — rc=0, коммит ДМ1.

- 05.12 — ДМ2 начата: domain `access/` (`Role`, `Permission`, `AccessPolicy`, `Principal`, `RestaurantScope`, `ResolvePrincipal` с кэшем 30 с, `CheckDeviceAccess`), JWT всех ролей, `permitted(...)` на каждом маршруте, `GET /me`, область наблюдателя (списки, 404 на чужое, сводка, инциденты, WS), закрытие WS при выходе и `revokeAll` (RV-15), V5 (роли, `user_restaurants`, `audit_log`, подтверждения, групповые команды), `UpsertUser` с ролью и ресторанами, seed (support → support, observer), CLI `user`. `EndpointAccessMatrixTest`. Гейт 2.1–2.4: №1 rc=1 (длина строк, Konsist: вложенный класс в use case), №2 rc=0 → коммит. Rulings 642–646.

- 05.12 — ДМ2 2.1–2.4 закоммичены (`a0cbed8`). 2.5 аудит: domain `audit/` (`AuditActor`, `AuditRecord`, `AuditTrail` — запись в транзакции изменения, `ListAudit`), запись в создании и правке ресторана (diff полей), `desired`, командах, тревогах, инцидентах, выпуске кодов (без кода), выводе устройства, входе (успех и отказ — отдельной транзакцией), выходе; `ExposedAuditRepository`, `GET /audit`. Гейт rc=0 → коммит.

- 05.12 — аудит закоммичен (`45edb9d`). 2.6–2.8: подтверждение опасных команд (`CommandConfirmations`, 428 → `X-RF-Confirm`, 412), групповые команды (`SendGroupCommand`, `GetGroupCommand`, broadcast-публикация, `group_commands`), `test-backend.sh` — роли, 428/412, аудит (`bash -n`; прогон — ДМ15/ДМ17, реш. 646). Rulings 647–649. Гейт rc=0 → коммит; ДМ2 закрыта.

- 05.12 — ДМ3: CA устройств — отдельный корень (`make-ca.sh`, `test-make-ca.sh` зелёный локально), листенер 8884 (`require_certificate`, `use_identity_as_username false`), compose (8884, секрет `device-ca-key` только у backend, `RF_PROVISIONING_MTLSPORT`); DynSec-роли ресторанов (`ensureRestaurantRole`, клиент с ролями `device` + `rest-<id>`, снятие при выводе, ACL backend на broadcast), `dynsec-sync` (CLI, `SyncBrokerAccounts`); `CertificateAuthority` → `BouncyCastleCertificateAuthority`, V6 `device_certificates`, CSR при провижининге, `POST /devices/self/certificate`, отзыв при выводе; `test-security.sh` (`bash -n`). Rulings 650–652. Гейт rc=0 → коммит.

- 05.12 — ДМ4 4.1 закоммичена (`59ab0d5`). 4.2 профили: `profile/` (`ProfileScope`, `ParamProfile`, `DesiredResolver` — порядок `global ⊕ role ⊕ restaurant ⊕ device`, реш. 653; `ProfileArea`, `UpdateProfile` — пересчёт пачками по 500, публикация и `shadow_changed` после commit; «X из Y», итоговый `desired`, `EnsureDefaultProfiles` при старте), слой устройства из `PUT /shadow`, `DesiredRules` с ключами Д, V7 `param_profiles`, маршруты профилей. Заявки B: `devicesTotal`/`devicesOnline`, `clearWorkHours`, `shadow_changed` в контракте (реш. 654, 655). Гейт rc=0 → коммиты: контракт `dad706c`, профили — следующий.
- 05.12 — 4.2 закоммичена (`10d7f29`, контракт — `dad706c`). 4.3–4.5: `rule/` (каталог, переопределения, резолвер, CRUD с аудитом), длительность и часы (`mature_conditions`), R-10 (деградация в тике инцидентов), R-11 (`device_apps`, `server_rules`), R-12, V8, маршруты `/alert-rules*`, `GET /devices?app=&appVersionLt=`, `test-backend.sh` (часы → аудит, профиль → «X из Y», каталог). Реш. 656. Гейт rc=0 → коммит; ДМ4 закрыта.
- 05.12 — ДМ5: V9 (гипертаблицы, хранение 30 сут) и V10 (`probe_1h`, `telemetry_1h`, вне транзакции), `availability/` (`BucketPlanner`, `LatencyHistogram`, `GetAvailability`), `report/` (три отчёта, `CsvWriter`, `ReportTables`), `ExposedAvailabilityRepository`/`ExposedReportRepository`, `GET /availability`, `GET /reports/*`, последние `x-planned` сняты, шаг 8c `test-backend.sh`. Реш. 657. Гейт rc=0 (первый прогон) → коммит; ДМ5 закрыта.
- **ДМ3 закоммичена: `be419ac`** (DynSec-роли ресторанов, CA устройств, mTLS 8884, сертификаты) — поток C может начинать ДМ13 после `git merge stage/3-diploma`.

- 05.12 — ДМ4 4.1: рабочие часы ресторана (domain, `RestaurantRules` + `WorkSchedule.validate`, код неизменяем), `RestaurantRulesTest` по общей фикстуре (32 случая), V7 (`work_hours`, `param_profiles`, `alert_rules`, `device_apps`, `shadows.delta_since`), API `workHours`. Гейт №1 rc=1 (длина строки), №2 rc=0 → коммит.

**Последний зелёный коммит:** `4e302de` (ДМ5). **Текущий шаг:** поток A завершён (ДМ1–ДМ5). **Дальше:** ДМ15 — слияние B и C оркестратором. **Известные проблемы:** `console/feature/alerts/alerts-data` `AlertsRepositoryTest` «lists load three states in parallel» нестабилен (порядок параллельных запросов; при повторе зелёный) — для B. Тест агента `CommandMapperTest` исключает `unlock_task` до ДМ10 (C снимает, реш. 641).

## Изменения контракта

После коммита ДМ1 контракт меняет только A через Ruling (реш. 611). Записи — «дата · что · Ruling · кого касается».

- 05.12 · `ProfileScopes.ALL` = `[global, role, restaurant, device]` — порядок слияния слоёв профиля: **ресторан главнее роли** (как у правил); фикстура `rest-console-resolved-desired.json` переупорядочена · реш. 653 · B (ДМ8 профили: показ наследования по порядку `ALL`).
- 05.12 · WebSocket `shadow_changed`: `WsTypes.SHADOW_CHANGED`, `WsServerMessage.ShadowChanged(ts, WsShadowChangedDto{deviceId, restaurantId, version})`, фикстура `ws-shadow-changed.json`, схема `WsShadowChanged`; наблюдателю — только своих ресторанов · реш. 654 · B (заменить разбор из `Unknown` на типизированное сообщение; формат `{"deviceId": …}` совместим — добавлены `restaurantId` и `version`).
- 05.12 · `RestaurantDto.devicesTotal`, `RestaurantDto.devicesOnline` (необязательные; заполняются в `GET /restaurants` и `GET /restaurants/{id}`) · реш. 655 · B (убрать подсчёт по `GET /devices`).
- 05.12 · `UpdateRestaurantRequestDto.clearWorkHours: Boolean?` — `true` сбрасывает рабочие часы (ресторан открыт всегда); вместе с `workHours` — 400 `clearWorkHours:with_work_hours`; фикстура `rest-console-update-restaurant-request-clear-hours.json` · реш. 655 · B (вместо недели `00:00–24:00`).
- 05.12 · ДМ5: DTO не менялись. В `openapi.yaml` сняты последние `x-planned` (`GET /availability`, `GET /reports/{restaurants,problem-devices,backend}`) и описана семантика: окна по умолчанию (24 ч / 7 сут, ≤ 366 сут), выбор корзины и `bucket:too_fine|unsupported`, `null` у пустой корзины, p95 по гистограмме для корзин ≥ 1 ч, топ-20 «проблемных», формат CSV (BOM, `;`, десятичная запятая, CRLF, `'` перед формулой, ISO 8601 в зоне ресторана, `Content-Disposition`) · реш. 657 · B (ДМ8 «Доступность», ДМ9 «Отчёты»).

## Итог потока A (ДМ1–ДМ5)

**Коммиты:** ДМ1 `6f1d4e9`; ДМ2 `a0cbed8` (доступ), `45edb9d` (аудит), `6ddb065` (подтверждение и групповые команды), `b050828` (handoff); ДМ3 `be419ac`, `a2ec5a7` (handoff); ДМ4 `59ab0d5` (рестораны), `dad706c` (контракт по заявкам B), `10d7f29` (профили), `48075b4` (правила), `bcf719d` (handoff); ДМ5 `4e302de`.

**Метрики на `4e302de`:** гейт `build detekt koverVerifyCi :konsist-tests:test` rc=0; 2 476 тестов, 0 упавших; покрытие проекта 96,54 %, `server:domain` 98,30 %. Миграции V5–V10; в `openapi.yaml` нет `x-planned`.

**Отклонения от плана (Rulings 630–657):** mTLS — вариант 2 «сертификат + пароль DynSec» (630); CA устройств — отдельный корень; порядок слоёв профиля `global ⊕ role ⊕ restaurant ⊕ device` (653); ошибки валидации правил — 400, а не 422; R-12 — от времени последнего изменения `desired` (656); Timescale — V9/V10 вместо V8/V9; `upRatio` — доля успешных проб, сутки — UTC, p95 за ≥ 1 ч — ± корзина (657); изменения контракта после ДМ1 — раздел «Изменения контракта» (`dad706c` — отдельным коммитом, полный гейт прошёл на следующем коммите `10d7f29`).

**Не проверено (реш. 646, проверяется в ДМ15/ДМ17 на стенде):** `deploy/test-backend.sh` (разделы 8a–8c: роли, 428/412, аудит, часы, профиль «X из Y», Timescale 4/2, время `GET /availability` за 30 сут — цель ≤ 1 с при 40 ресторанах и 5 000 устройств, CSV), `deploy/test-security.sh` (TLS-листенер 8884, отказы, 0x87, отзыв), `deploy/certs/test-make-ca.sh` на стенде — проверены только `bash -n` (`test-make-ca.sh` — зелёный локально); доставка broadcast проверена в Testcontainers без TLS (первый листенер, реш. 652).

**Что нужно потокам:** B — подстроиться под «Изменения контракта» (порядок `ProfileScopes.ALL`, `shadow_changed`, счётчики устройств, `clearWorkHours`) и семантику `/availability`, `/reports/*` (реш. 657); C — снять исключение `unlock_task` в `CommandMapperTest` (реш. 641), подключаться к 8884 с сертификатом **и** паролем DynSec (реш. 630), продлевать сертификат через `POST /devices/self/certificate` не чаще раза в час (реш. 651).

## ДМ5. TimescaleDB, доступность, отчёты

Коммит: `4e302de`.

| Что | Где |
|---|---|
| V9: гипертаблицы `telemetry`, `probe_results`, `events` (ключ `(id, ts)`), `probe_agg_1m`; суточные чанки, `migrate_data`, хранение 30 сут | `V9__timescale.sql` |
| V10 (вне транзакции, `.sql.conf`): `probe_1h` (ресторан × цель × час, гистограмма `le_100…le_5000`), `telemetry_1h` (устройство × час); реальное время, обновление 30 мин / 7 сут, хранение 1 год | `V10__timescale_caggs.sql` |
| Доступность: окно и выбор корзины (5 мин сырые / 1 ч / 1 сут из `probe_1h`), p95 точный или по гистограмме, пустая корзина — `null`, инциденты цели в окне, область наблюдателя | `availability/` (`BucketPlanner`, `LatencyHistogram`, `GetAvailability`), `ExposedAvailabilityRepository` |
| Отчёты: доступность ресторанов (online по сессиям + `api`), проблемные устройства (топ-20), бэкенд (`api`, p95, инциденты по видам); CSV — `CsvWriter`, `ReportTables` | `report/`, `ExposedReportRepository` |
| API: `GET /availability`, `GET /reports/{restaurants,problem-devices,backend}?format=json\|csv` (вложение), права `availability.read` / `report.read`, строки матрицы доступа; `x-planned` в спецификации не осталось | `ReportRoutes`, `EndpointAccessMatrixTest`, `OpenApiSpecTest` |
| Стенд: шаг 8c `test-backend.sh` — гипертаблицы/агрегаты 4/2, время `GET /availability` за 30 сут, CSV с BOM и вложением (`bash -n`; прогон — ДМ17) | `deploy/test-backend.sh` |

**Тесты:** `BucketPlannerTest` (13 строк выбора корзины и источника, выравнивание, окно), `LatencyHistogramTest` (6 строк p95), `GetAvailabilityTest` (5 мин и час на синтетике, `null` пустых корзин, инциденты, область, ошибки), `CsvWriterTest` (22 ячейки: кавычки, формулы, доли, зоны; документ с BOM и CRLF), `ReportTablesTest`, `ReportsTest` (доли online с устройством, созданным в окне, и выведенным; ранжирование и топ-20; бэкенд с инцидентами по видам; область и окно), `ReportRoutesTest`; Testcontainers: `TimescaleOnPostgresTest` (гипертаблицы, чанки, политики, агрегаты в `timescaledb_information.*`, гистограмма `probe_1h`, `telemetry_1h`, перенос данных П миграцией V9 в отдельной БД), `AvailabilityOnPostgresTest` (известные up/down → доли и p95 сырых, часовых и суточных корзин; итоги окна; `GetAvailability` целиком; время online и тревоги окна). Весь набор `server:data` проходит на гипертаблицах.

**Метрики:** гейт rc=0 с первого прогона; 2 476 тестов, 0 упавших; покрытие проекта 96,54 %, `server:domain` 98,30 % (`availability`, `report` — 100 %).

**Отклонения:** миграции V9/V10 вместо V8/V9 плана (V8 занята ДМ4, реш. 656); `upRatio` — доля успешных проб, сутки — по UTC, p95 за ≥ 1 ч — ± корзина (реш. 657); фоновые задания Timescale в тестах выключены; производительность `GET /availability` (≤ 1 с, 40 ресторанов × 30 сут, 5 000 устройств) не измерена — шаг 8c на стенде в ДМ17 (реш. 646).

## ДМ4. Рестораны, профили, правила, R-10…R-12

Коммиты: `59ab0d5` (рабочие часы, V7), `dad706c` (изменения контракта по заявкам B), `10d7f29` (профили), коммит 4.3–4.5 (правила, R-10…R-12).

| Что | Где |
|---|---|
| Рабочие часы ресторана, код неизменяем, `clearWorkHours`, счётчики устройств; `RestaurantRulesTest` по общей фикстуре | `restaurant/`, `RestaurantRoutes` |
| Профили: порядок `global ⊕ role ⊕ restaurant ⊕ device` (реш. 653), `DesiredResolver`, `UpdateProfile` (пачки по 500, `shadow_changed`), «X из Y», итоговый `desired`, профили ролей при первом старте, слой устройства из `PUT /shadow`, `DesiredRules` с ключами Д и `gateway` | `profile/`, `ProfileRoutes` |
| Правила: каталог R-01…R-12, переопределения (`alert_rules`), резолвер «ресторан > роль > глобально > каталог», длительность и рабочие часы (`mature_conditions`, 15 с), R-06 по настройкам | `rule/`, `AlertProcessor`, `MatureConditions`, `RuleRoutes` |
| R-10 деградация (`percentile_cont` p95 `api` за 5 мин, без отказа), R-11 устаревшая версия (`device_apps`, `minAppVersions`), R-12 тень не применена; V8 | `DegradationDetector`, `EvaluateServerRules` (60 с), `ExposedRuleRepositories` |

**Тесты:** `RestaurantRulesTest` (32 случая фикстуры), `ProfilesTest` (12 строк слияния, пересчёт только своей области, конфликт версии, ошибка документа, «X из Y» с 4 причинами, слой устройства), `RulesTest` (10 строк резолвера, граница длительности ±1 с и ручное закрытие, рабочие часы через полночь, таблица деградации, R-11/R-12 открытие и закрытие, валидация переопределений, приём версий приложений), `ProfileRoutesTest`, `RuleRoutesTest`, Testcontainers: профили, правила, `device_apps` и фильтр по версии, p95 по `probe_results`.

**Метрики:** гейт rc=0; 2 439 тестов, 0 упавших; покрытие проекта 96,51 %, `server:domain` 98,54 % (`profile` 94,7 %, `rule` 100 %).

**Отклонения:** порядок слоёв профиля (реш. 653); R-12 считается от последнего изменения `desired`, `shadows.delta_since` не используется (реш. 656); невалидные правила — 400, не 422; Timescale — миграции V9/V10.

## ДМ3. Брокер: DynSec-роли ресторанов, mTLS, CA устройств

| Что | Где |
|---|---|
| CA устройств — отдельный самоподписанный корень (EC P-256, 5 лет, `pathlen:0`), ключ `device-ca/device-ca.key` (600) — только backend (секрет `device-ca-key`); брокеру — только `device-ca.crt` | `deploy/certs/make-ca.sh`, `test-make-ca.sh` (+ проверки: отдельный корень, ключ не в `broker/`/`public/`, не перевыпускается) |
| Листенер 8884: `require_certificate true`, `use_identity_as_username false`, `cafile` = CA устройств; 8883 — как было | `deploy/mosquitto/mosquitto.conf`, `docker-compose.yml` |
| Роли ресторанов `rest-<id>`, клиент с ролями `device` + `rest-<id>`, снятие при выводе, ACL backend на broadcast, `dynsec-sync` | `DynSecBrokerAccounts`, `SyncBrokerAccounts`, CLI `dynsec-sync`, `dynsec-roles.sh` |
| `CertificateAuthority` → `BouncyCastleCertificateAuthority` (P-256, подпись CSR, `CN = deviceId`, `clientAuth`, 90 сут), `device_certificates` (V6), CSR при провижининге (`certificate`, `mtls` в ответе), `RenewCertificate` + `POST /devices/self/certificate`, отзыв при выводе | `server/domain/.../provisioning/`, `server/data/.../security/`, `ProvisioningRoutes` |
| Конфиг: `provisioning.mtlsPort` (включает mTLS), `mtls.caCertFile`, `mtls.caKeyFile`, `mtls.validityDays` | `application.yaml`, `AppConfig`, `RuntimeConfig` |
| Проверки стенда | `deploy/test-security.sh` (`bash -n`; прогон — ДМ15/ДМ17) |
| Общая фикстура CSR для агента (ДМ11) | `docs/protocol/fixtures/csr-p256.pem` (ключ не сохранялся) |

**Тесты:** `CertificatesAndBrokerRolesTest` (CSR → сертификат и mTLS, без CSR и при выключенном mTLS — без сертификата, неверный CSR откатывает провижининг, продление раз в час и замена, отзыв при выводе, `dynsec-sync` с отказами), `BouncyCastleCertificateAuthorityTest` (цепочка, подпись CA, `CN`, EKU, срок, 128 бит; фикстура агента; ключ SEC1 от `openssl`; таблица отказов: пусто, мусор, сертификат вместо CSR, RSA, P-384, битая подпись), `RestaurantBroadcastTest` (Testcontainers: устройство ресторана A получает broadcast A, B — нет; публикация устройства в broadcast — 0x87; идемпотентность ролей; после снятия роли и отключения — отказ), `MtlsRoutesTest`, конфиг mTLS и `dynsec-sync` в `CliAndConfigTest`, `device_certificates` в Testcontainers.

**Отклонения:** роль ресторана создаётся при провижининге и `dynsec-sync`, а не при создании ресторана (реш. 650); `test-security.sh` и `test-make-ca.sh` на стенде не прогонялись внутри вехи (реш. 646, `test-make-ca.sh` прогнан локально — зелёный).

## ДМ2. Роли, доступ, аудит, опасные и групповые команды

Коммиты: `a0cbed8` (роли, права, область наблюдателя, `/me`), `45edb9d` (аудит), коммит 2.6–2.8 (подтверждение, групповые команды, стенд).

| Что | Где |
|---|---|
| Роли и права: `Role`, `Permission` (= `PermissionCodes`), таблица `AccessPolicy`, `Principal`, `RestaurantScope`; `ResolvePrincipal` (рестораны наблюдателя, кэш 30 с), `CheckDeviceAccess` (чужое — 404) | `server/domain/.../access/` |
| Права на маршрутах: `permitted(Permission)` (узел `PermissionSelector`), 403 `forbidden`, JWT всех ролей; область наблюдателя — фильтры списков устройств и тревог, сводка, инциденты (чужие рестораны вырезаются), рестораны, команды, WS (события, подписки, сводка по области) | `server/api/.../access/`, маршруты |
| Закрытие WS при выходе и `revokeAll` — `RealtimeEvent.SessionsRevoked` → 4401 `session_revoked` (RV-15) | `Logout`, `RefreshSession`, `RealtimeHub` |
| V5: `CHECK` ролей, `user_restaurants`, `audit_log`, `command_confirmations`, `group_commands`, `commands.group_id`, `cmd_id` 160 | `server/data/.../V5__access_audit.sql` |
| Пользователи: `UpsertUser(login, password, role, restaurantCodes)`, seed (`support` → support, `observer` — MSK-01/02), CLI `user` | domain, `server:app`, `deploy/seed/users.yaml`, `prepare-stand.sh` |
| Аудит: `AuditTrail` в транзакции изменения, `ListAudit`, `GET /audit` | `server/domain/.../audit/` |
| Опасные команды: `CommandConfirmations` (428 → `X-RF-Confirm`, 412) | `server/domain/.../command/Confirmations.kt` |
| Групповые команды: `SendGroupCommand`, `GetGroupCommand`, публикация broadcast, `ExposedGroupCommandRepository` | `server/domain/.../command/`, `HiveMqPublisher` |
| Стенд: `test-backend.sh` — `/me` трёх ролей, наблюдатель 403/404, support → 403 на `reboot`, admin 428 → 201 → 412, аудит | `deploy/test-backend.sh` (`bash -n`; прогон — ДМ15, реш. 646) |

**Тесты:** `AccessPolicyTest` (22 права × 3 роли), `AccessUseCasesTest`, `EndpointAccessMatrixTest` (все 39 маршрутов: таблица = маршруты Ktor с их правом; каждая роль × маршрут → 403 ровно там, где запрещает политика; без токена 401; обязательные строки плана), `RealtimeScopeTest`, `AuditTrailTest` (табличный «действие → запись», откат, секреты), `AuditRouteTest`, `DangerousAndGroupCommandsTest` (токен: чужой пользователь, другая цель, тип, параметры, неизвестный, истёкший, повтор), `ConfirmationAndGroupRoutesTest`, Testcontainers: роли (`CHECK`), `user_restaurants`, `audit_log`, `group_commands`, подтверждения, длинный `cmdId`.

**Метрики:** гейт rc=0; 2 400 тестов, 0 упавших; покрытие строк проекта 96,69 %; `server/domain` `access`, `audit`, `command/usecase` — 100 %, `command` — 97,5 %.

**Отклонения:** доставка broadcast двум устройствам ресторана (Testcontainers) — в ДМ3 вместе с DynSec-ролями ресторанов (план 2.7 это допускает); проверки стенда не прогонялись (реш. 646).

## ДМ1. Контракт, спайк mTLS, зависимости

### 1.0 Протокол спайка mTLS + DynSec

Каталог `/tmp/rf-mtls-spike` (700, вне git, тестовые ключи не выводились), брокер `eclipse-mosquitto:2.1.2-alpine` (mosquitto 2.1.2, libssl3 3.5.9) в отдельной docker-сети без публикации портов, клиенты — `mosquitto_pub/sub` в контейнере того же образа (MQTT 5). PKI (OpenSSL 3.6.4, EC P-256): корень стенда → `device-ca` (`pathlen:0`) → клиент `CN=d-spike-01` (EKU `clientAuth`); отдельно — чужой корень и клиент с тем же CN. DynSec: роль `device` с ACL по `%u` (`rf/v1/dev/%u/#`), по умолчанию всё запрещено. Листенеры: 8883 — TLS + пароль (как на стенде), 8884 — `cafile` = цепочка (корень + `device-ca`), `require_certificate true`.

**Вариант 1 — `use_identity_as_username true`, без пароля**

| Проверка | Результат |
|---|---|
| (а) сертификат `CN=d-spike-01`, без пароля | CONNACK 0, username = CN |
| (а) публикация в свой `rf/v1/dev/d-spike-01/telemetry` | PUBACK 0, подписчик-админ получил |
| (а) публикация в чужой `rf/v1/dev/d-other/telemetry` | PUBACK 135 (Denied PUBLISH) |
| (а) CN, которого нет в DynSec | **CONNACK 0**, прав нет (PUBACK 135) |
| (а) логин/пароль вместе с сертификатом | игнорируются, username = CN |
| **(б)** `disableClient` при активной сессии | сессия выкинута («administrative action») |
| **(б)** повторный вход после `disableClient` | **CONNACK 0, PUBACK 0 — не выполнено** |
| (б) `enableClient` | доступ на месте |
| (в) сертификат чужого CA | TLS-отказ `unknown ca` |
| (в) без сертификата | TLS-отказ `certificate required` |
| (г) 8883, верный пароль / неверный / отключённый клиент | CONNACK 0 / 135 / 135 |

Причина: при `use_identity_as_username true` брокер не вызывает basic-auth DynSec — флаг `disabled`, пароль и привязка clientid не проверяются, а ACL роли продолжают действовать.

**Вариант 2 — `use_identity_as_username false`, сертификат + логин и пароль DynSec**

| Проверка | Результат |
|---|---|
| сертификат + верный пароль | CONNACK 0, PUBACK 0 |
| сертификат без логина / с неверным паролем | Not authorized |
| пароль без сертификата | TLS-отказ `certificate required` |
| чужой CA + верный пароль | TLS-отказ `unknown ca` |
| **после `disableClient`** | **CONNACK 135 — выполнено** |
| после `enableClient` | CONNACK 0 |
| сертификат `CN=d-spike-01` + логин другого устройства | CONNACK 0 — брокер CN с логином не связывает |
| сертификат только с EKU `serverAuth` | TLS-отказ `unsupported certificate` |

**Подводные камни для ДМ3.** (1) В `cafile` нужна цепочка до корня: с одним промежуточным `device-ca` отказ и своим клиентам. (2) Если в `cafile` лежит корень стенда, 8884 принимает любой его сертификат с `clientAuth` — поэтому `device-ca` делается отдельным корнем, и в `cafile` 8884 лежит только он (реш. 630). (3) CN ≠ логин брокер не ловит — привязку держит сервер при выпуске (CN = `deviceId`), компенсации — пароль DynSec, отзыв, срок 90 сут. (4) При `disableClient` активная сессия рвётся сразу. (5) `tls_version tlsv1.2` — минимум; фактически согласуется TLS 1.3.

**Ruling 630:** вариант 2. Блокера нет, mTLS остаётся в объёме.

### 1.1–1.5 Что вошло в контракт

| Что | Где |
|---|---|
| Рабочие часы `WorkSchedule` (`isOpen`, `validate`), `WeekDay`, `WorkInterval`, `WorkScheduleError` | `shared/shadow/.../WorkSchedule.kt` (реш. 620, 631) |
| Слияние слоёв `ShadowMerge.merge/diff`, слой `ShadowLayer` (удаления — пути) | `shared/shadow/.../ShadowMerge.kt` (реш. 618, 632) |
| Типы целей `ProbeTypes`, `gateway` без `url` в `validateDesired` | `shared/shadow/.../ProbeTypes.kt`, `DesiredValidation.kt` (реш. 633) |
| MQTT: `unlock_task`, `CommandTypes.DANGEROUS`, `groupId`, broadcast `rf/v1/rest/{id}/broadcast` + `BroadcastCommandDto`, `GroupCommandIds`; `desired`/`reported` — `workHours`, `timezone`, `kiosk`, `allowedApps`; телеметрия `light`, `hwTemps`; событие `motion` | `shared/protocol/.../{CommandTypes,Topics}.kt`, `dto/*` (реш. 614, 637) |
| Слой профиля в JSON (`null` → удаление) | `ShadowJson.layerFromJson/layerToJson` |
| REST: `MeDto`, `PermissionCodes`, `UserRoleCodes`; `AuditRecordDto`, `AuditActions`, `AuditObjectTypes`; `CommandConfirmationDto`, `GroupCommandRequestDto`, `GroupCommandDto`, `CommandDto.groupId`; `WorkHoursDto` в ресторанах, `code` убран из PATCH; профили (`ParamProfileDto`, `ParamProfilePutDto`, `AppliedReportDto`, `ResolvedDesiredDto`); правила (`RuleSpecDto`, `AlertRuleDto`, `AlertRuleWriteDto`); доступность и отчёты (`AvailabilityDto`, `ReportDto<T>` и строки); `RuleIds.R10…R12`, `IncidentKinds.DEGRADATION` | `shared/protocol/.../rest/console/*` (реш. 612–615, 618–620, 634, 635, 640) |
| Провижининг: `csr` в запросе, `certificate` и `mtls` в ответе, `CertificateRenewRequestDto`, `CertificateDto`, `RestPaths.SELF_CERTIFICATE`; QR `ProvisioningQr` | `shared/protocol/.../rest/{ProvisionDto,ProvisioningQr}.kt` (реш. 616, 624, 639) |
| Пути консоли Д и заголовок `X-RF-Confirm` | `ConsolePaths` |
| Фикстуры: 33 новых (сообщения и поля Д) + `restaurant-validation-cases.json` (32 случая); `rest-console-update-restaurant-request.json` — без `code` | `docs/protocol/fixtures/` (реш. 636) |
| OpenAPI 2.0.0-diploma: 21 операция Д с `x-planned`, новые параметры `GET /devices` (`app`, `appVersionLt`), 428/412/403/422, 30 новых схем | `docs/openapi.yaml` = `server/api/.../documentation.yaml` |
| Версии: BouncyCastle 1.87 (подключён к `server:data`), ZXing 3.5.4, CameraX 1.5.3 | `gradle/libs.versions.toml`, блоки `# Д — …` (реш. 638) |
| Konsist: доменные пакеты Д без фреймворков; BouncyCastle только в `server:data`; ZXing и BouncyCastle запрещены в domain | `konsist-tests/.../ArchitectureTest.kt` |

**Поведение не менялось**, кроме двух мест контракта: `PATCH /restaurants/{id}` игнорирует `code` (реш. 620), `ProvisionRequestDto.toString` больше не выводит код (реш. 639). На проводе П всё прежнее: новые поля необязательны и не пишутся.

**Тесты (TDD: сначала красные — нет классов).** `WorkScheduleTest` (22 строки `isOpen`, 18 строк `validate`, полночь вс → пн), `ShadowMergeTest` (17 строк слияния, 9 строк `merge ∘ diff = id`, минимальность `diff`), `DesiredValidationTest.gatewayProbeNeedsNoUrl`, `DiplomaContractTest` (QR — 17 строк разбора, broadcast, слой в JSON, рабочие часы, пути, коды, секреты), `FixtureRoundTripTest` (все фикстуры, обратная совместимость П, `motion`, сверка фикстуры валидации с `WorkSchedule`), `ConsoleContractTest` (+31 схема Д), `OpenApiSpecTest`, `RegistryRoutesTest` (PATCH с `code`).

### Метрики

- Гейт `./gradlew build detekt koverVerifyCi :konsist-tests:test --continue`: №1 rc=1 (реш. 641), №2 rc=0.
- Тесты: 2 367, 0 упавших (на старте этапа — 2 333).
- Покрытие строк (Kover `ci`): проект 96,77 % (на старте — 96,81 %); `shared:shadow` 100 %; `shared:protocol` — пакеты `protocol` и `rest` 100 %, `rest.console` 97,5 %, `dto` 96,6 %.
- Не проверено: Gradle-резолв CameraX и ZXing в модулях агента и консоли (за C и B, реш. 638); маршрутов Д ещё нет — только контракт.

### Что нужно знать B и C

- Контракт — только чтение; изменение — строкой в своём «Прогрессе» и Ruling своего диапазона, A вносит его Ruling 630–669 и записью в «Изменения контракта».
- **B:** права — `GET /me.permissions` (`PermissionCodes`); опасные команды — `428` + `CommandConfirmationDto`, повтор с `ConsolePaths.CONFIRM_HEADER`; глобальный профиль — `ConsolePaths.paramProfile(ProfileScopes.GLOBAL, null)` (`ref = "-"`); перед `PUT` профиля — `ShadowJson.layerFromJson` + `ShadowMerge.merge` + `validateDesired`; рабочие часы — `WorkHoursDto.toSchedule().validate()`, ошибки — `WorkScheduleError.field`; общая фикстура валидации — `docs/protocol/fixtures/restaurant-validation-cases.json` (`base` + `patch` → `field`/`reason`); QR — `ProvisioningQr.encode(ProvisioningQrPayload(api, code))`; маршруты Д до ДМ2–ДМ5 отвечают 404 — работать на `MockEngine` и фикстурах.
- **C:** `unlock_task` (Device Owner, без параметров; в `CommandMapperTest` снять `PLANNED_IN_DM10`, реш. 641); broadcast — подписка `Topics.restaurantBroadcast(restaurantId)`, `BroadcastCommandDto.appliesTo(role)` → `toRequest(deviceId)`; `desired.kiosk`/`allowedApps`/`workHours`/`timezone` необязательны (`allowedApps = null` — не управляется); цель `gateway` — `url` пустой, `validateDesired(..., probeType)`; телеметрия `light`, `hwTemps`, событие `motion` (`MotionKinds`); QR — `ProvisioningQr.parse` (ошибки — константы `ProvisioningQr.*`); mTLS — **сертификат и пароль DynSec** на `ProvisionResponseDto.mtls` (реш. 630), CSR — в `ProvisionRequestDto.csr`, продление — `RestPaths.SELF_CERTIFICATE`; BouncyCastle в агенте — только `testImplementation(libs.bouncycastle.bcpkix)`; CameraX 1.5.3 — Gradle-резолв за C (реш. 638).
