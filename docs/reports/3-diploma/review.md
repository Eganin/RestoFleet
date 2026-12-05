# Ревью этапа Д (ДМ16)

Дата: 05.12.2026. Объём: весь diff `main..stage/3-diploma` (691 файл, +34 720 / −877), потоки A, B, C слиты (`ee57310`). Ревью только по коду: сборка, тесты и стенд не запускались (параллельно шёл гейт). Строки указаны по ветке `stage/3-diploma` на `ee57310`.

Контекст: `docs/stages/3-diploma.md`, `docs/architecture.md`, `decisions.md`, `D-backend.md`, `D-console.md`, `D-agent.md`; акценты — план ДМ16.

Сокращения путей:
- `SD` = `server/domain/src/main/kotlin/ru/restofleet/server/domain`
- `SA` = `server/api/src/main/kotlin/ru/restofleet/server/api`
- `SDA` = `server/data/src/main/kotlin/ru/restofleet/server/data`
- `MIG` = `server/data/src/main/resources/db/migration`
- `AD` = `agent/domain/src/commonMain/kotlin/ru/restofleet/agent/domain`
- `AGD` = `agent/data/src/main/kotlin/ru/restofleet/agent/data`
- `CF` = `console/feature`

Пометки: **[код]** — подтверждено чтением кода; **[предп.]** — предположение, проверить на стенде; **[оценка]** — производительность оценена по SQL и сложности, без замера.

## Сводка

| Уровень | Число |
|---|---|
| Critical | 0 |
| Important | 20 |
| Minor | 58 |
| Известные дефекты (подтверждены) | 5 |

Critical не найдено: BOLA для наблюдателя закрыт на всех путях, матрица ролей соответствует `AccessPolicy`, токен подтверждения одноразовый и атомарный, ключи CA не попадают в git, release-агент без отладочной поверхности. Главные риски — жизненный цикл прав (роль из JWT, сессии после смены пароля), отзыв сертификатов только в БД, производительность пересчёта профилей и `availability` на 10 000, потеря телеметрии в буфере агента, вероятная несовместимость ключа AndroidKeyStore с TLS.

---

## Important

### Роли, доступ, сессии

**RV-1. Роль берётся только из JWT, scope WS фиксируется при подключении: понижение роли и отвязка ресторана действуют до 15 мин** [код]
- `SA/auth/Security.kt:73` — роль кладётся в claim; `SD/access/usecase/ResolvePrincipal.kt:25-26` — роль читается из claim, из БД (кэш 30 с) только рестораны наблюдателя; `SA/ws/RealtimeRoute.kt:35,41` — `hub.register(..., user.scope)` и проверка подписок используют scope момента подключения, соединение живёт до `exp`.
- Сценарий 1: admin понижен до observer через CLI → старый access-токен ещё до 15 мин даёт опасные команды, вывод устройств, правку правил.
- Сценарий 2: у наблюдателя отвязан ресторан → REST перестаёт показывать его через ≤ 30 с, а WS продолжает слать `device_status`, `alert`, `incident`, `shadow_changed` и телеметрию этого ресторана до истечения токена.
- KDoc `ResolvePrincipal.kt:14` обещает «≤ 30 с» — для роли и WS это неверно; расходится с духом реш. 612 («права не в JWT»).
- Исправление: в `ResolvePrincipal` читать роль из БД вместе с ресторанами (тот же кэш), при расхождении с claim — 401. В WS периодически (раз в `expiryCheckMillis`) пересчитывать scope и при изменении закрывать соединение 4401.

**RV-2. Смена пароля или роли (`UpsertUser`) не отзывает сессии; отключить пользователя нечем** [код]
- `SD/auth/usecase/UpsertUser.kt:51-55` — `save()` вызывает только `updatePassword`/`updateRole`, `refreshTokens.revokeAll` не вызывается; `RefreshSession.kt:81` при ротации проверяет лишь существование пользователя; признака «отключён» в `users` нет, удаления нет ни в CLI, ни в API.
- Сценарий: утёк пароль и refresh-токен support → админ меняет пароль через CLI (`server/app/.../Main.kt:84`) → злоумышленник ротирует refresh до 7 суток. CLI — отдельный процесс, `SessionsRevoked` через `SharedFlowEventBus` до сервера не дойдёт.
- Исправление: в `UpsertUser` при смене пароля/роли — `revokeAll(userId, now)` в той же транзакции; `user --disable` (`disabled_at`) с проверкой в `Login`/`RefreshSession`; для живых WS — межпроцессный сигнал (Postgres `NOTIFY`) или сверка «версии сессий» в `ResolvePrincipal` (закроет и RV-1).

**RV-3. Создание и изменение пользователя не пишутся в аудит** [код]
- `SD/auth/usecase/UpsertUser.kt:39-48`; вызовы — CLI `user` (`server/app/.../Main.kt:84`) и `seed/Seed.kt:78`.
- Сценарий: на VPS через CLI заводят admin или повышают observer до admin — в `audit_log` следа нет; на защите «все изменяющие действия в аудите» не выполняется.
- Исправление: действие `user.upsert` с актором `system`, в `details` — логин, роль, рестораны, признак «пароль изменён» (без пароля и хэша).

### Подтверждение опасных команд

**RV-4. Токен подтверждения групповой команды не привязан к `roles` и `ttlSec`** [код]
- `SD/command/Confirmations.kt:84-85,92-93` — `payloadHash` = `type` + `params`; `SD/command/usecase/SendGroupCommand.kt:64,79` — цель `restaurant:<id>`, `roles` в хэш не входят; сводка 428 — `"$type: $target"` без ролей и числа адресатов.
- Сценарий: admin подтвердил `reboot` для `roles=[kitchen]` ресторана X → в течение 120 с тем же токеном отправляется `roles=[]` → перезагружается весь ресторан. Эскалации нет (токен привязан к `userId`), но нарушено обещание реш. 647 «нельзя подтвердить изменённую команду»; консоль фиксирует `pending.roles`, риск — Swagger, скрипты, ошибка клиента.
- Исправление: в хэш — отсортированные `roles` и `ttlSec`; в `summary` 428 — роли и число адресатов; тест «другие roles → 412 mismatch».

### mTLS, брокер, развёртывание

**RV-5. Отзыв и замена сертификата существуют только в БД, брокер их не видит; продление раз в час позволяет накопить тысячи действующих сертификатов** [код]
- `deploy/mosquitto/mosquitto.conf:16-23` — у листенера 8884 нет `crlfile`; `SDA/db/ExposedDeviceCertificateRepository.kt:41-47`, `SD/provisioning/usecase/RenewCertificate.kt:42,50` — `replaceCurrent`/`revoked_at` только в таблице, `MIN_INTERVAL_MS` — 1 ч.
- Брокер не связывает CN с логином (реш. 630), поэтому любой непросроченный сертификат CA устройств — пропуск на 8884 на 90 суток; при продлении раз в час — до ≈ 2 160 параллельно действующих сертификатов на устройство.
- Сценарий: списанный (выведенный) планшет сохраняет сертификат; вместе с паролем любого активного устройства (утечка из бэкапа или с другого планшета) — вход на внешний листенер VPS. Реш. 651 «отзыв действует сразу» верно только для пароля.
- Дополнительно — гонка: два параллельных продления проходят проверку «раз в час» (нет блокировки строки, `RenewCertificate.kt:37-42`).
- Исправление: генерировать CRL из `device_certificates` (revoked/replaced), `crlfile` на 8884 с перечитыванием при выводе и продлении; `SELECT … FOR UPDATE` устройства при продлении. Если откладывается — записать остаточный риск в записке.

**RV-6. На Linux-VPS backend (uid 10001, `cap_drop: ALL`) не прочитает файлы секретов с правами 600** [предп.]
- `server/app/Dockerfile` (`USER 10001`), `deploy/docker-compose.vps.yml:145-159` (секреты — файлы хоста), `deploy/vps/README.md:56` (`chmod 600 vps/out/*`). VPS-профиль проверялся только на Docker Desktop macOS, где права bind-mount не применяются так же (реш. 261 это предсказывает).
- Сценарий: на первом реальном VPS `backend`/`migrate` не стартуют; очевидное «исправление» оператора — `chmod 644`, в том числе на `device-ca.key`.
- Исправление: `chown 10001:10001` + `chmod 400` в `deploy.sh` (или `user:` в compose под владельца файлов) и предпроверка владельца и прав ключа CA.

### Агент

**RV-7. Свёртка телеметрии и досылка буфера работают без общего замка — потеря и дубли телеметрии** [код]
- `AD/usecase/PublishTelemetry.kt:29` — после постановки в outbox вызывается `compactor`; `AD/usecase/TelemetryCompactor.kt:24,36` — `replace` записей часа; `AGD/outbox/RoomOutbox.kt:43-48` — свёртка вставляется с `id = ids.min()`; `AD/usecase/FlushOutbox.kt:57,71` — досылка держит в памяти пачку из 50 записей и удаляет их по `id` после отправки; её `Mutex` свёртку не охватывает.
- Сценарий: переподключение с буфером 9 000 записей → досылка взяла i1..i50 часа H, отправила i1 → тик телеметрии (> 80 %) сворачивает i2..i120 в запись с `id = i2` → досылка отправляет исходную i2 и `remove(i2)` удаляет свёртку → i51..i120 потеряны, i3..i50 уйдут дублями.
- Исправление: общий замок `FlushOutbox`/`TelemetryCompactor` (или не сворачивать при активной досылке); тест на чередование.

**RV-8. Ключ mTLS в AndroidKeyStore создаётся только с `DIGEST_SHA256` — TLS-рукопожатие, вероятно, не пройдёт** [предп., высокая вероятность]
- `AGD/mtls/KeystoreClientKey.kt:35-38` — `setDigests(KeyProperties.DIGEST_SHA256)`.
- Для неэкспортируемых ключей Conscrypt подписывает готовый хэш TLS через `NONEwithECDSA`; ключ без `DIGEST_NONE` такую операцию отклоняет. CSR подписывается `SHA256withECDSA` и проходит, поэтому провижининг «успешен», а MQTT на 8884 — нет. Тесты (`KeystoreClientKeyTest`, `MtlsListenerTest`) используют программные ключи (`SoftwareKeyEntries`), живой путь отложен на ДМ17 (реш. 705).
- Сценарий: на VPS (наружу только mTLS) все реальные агенты офлайн.
- Исправление: `setDigests(DIGEST_NONE, DIGEST_SHA256)`; проверить первым шагом ДМ17 на эмуляторе; в `KeystoreClientKey.kt:84` сравнивать открытые ключи по `encoded`, а не `equals` между реализациями.

**RV-9. Агент не восстанавливает mTLS сам: без ключа или сертификата устройство на VPS офлайн до перерегистрации** [код; последствие для VPS — по реш. 705, 715]
- `AD/usecase/RenewCertificate.kt:51-57` — продление только по сроку, при `mtls == null` — `NotEnrolled`; `AGD/mqtt/SessionPrerequisites.kt:27-35` — при отказе ключа сессия тихо уходит на парольный листенер; `AD/usecase/Provision.kt:85-89` — если ключ не создался, регистрация идёт по паролю.
- Сценарии: (а) сбой Keystore при регистрации → «успех» без mTLS, на VPS парольный 8883 закрыт, дозаписаться нечем; (б) после сброса хранилища ключей или обновления ОС (`mtls_key_missing`/`mismatch`) продление ждёт 2/3 срока — всё это время офлайн.
- Исправление: продлевать и при отказе ключа/цепочки, при `mtls == null` и известном `apiBaseUrl` — дозапись по CSR (Basic); ошибку mTLS показывать в статусе и мастере.

**RV-10. Команда `lock_task` молча отменяется следующим применением `desired`** [код]
- `AGD/deviceadmin/LockTaskAllowlist.kt:16` (`add` дописывает пакет), `AD/usecase/ApplyDevicePolicy.kt:48-51` (`setLockTaskPackages(allowed + kiosk.pkg)` перезаписывает список целиком), `AD/usecase/ApplyDesiredShadow.kt:55` (политики применяются и для той же версии).
- Сценарий: `allowedApps=[A]`, `kiosk` не задан; оператор шлёт `lock_task B` → `succeeded`, киоск B → обрыв сети → retained `desired` → allowlist `[self, A]` → система снимает B с lock task. То же при перезапуске сервиса (`ReapplyDevicePolicy`).
- Исправление: хранить пакет активной команды `lock_task` и учитывать его в `ApplyDevicePolicy` до `unlock_task`, либо явно задокументировать «`lock_task` действует до следующего `desired`» и рекомендовать `desired.kiosk` (реш. 702 описывает только обратный случай).

### Консоль

**RV-11. Наблюдатель видит кнопку «Подтвердить» в карточке инцидента** [код]
- `CF/incidents/incidents-ui/.../details/IncidentDetailsUiStateMapper.kt:26` — `canAcknowledge = i != null && !i.resolved && i.ackBy == null` без права; `IncidentDetailsScreen.kt:64`; в фиче incidents нет `can(...)`. На бэкенде `incident.manage` у observer нет (`SA/incident/IncidentRoutes.kt:53`).
- Сценарий: observer на Desktop (раздел «Инциденты» — новый в Д) → «Подтвердить» → 403. Нарушает реш. 671 (скрытие недоступных действий), заметно в ДМ17 (`--snapshot-tour` под observer).
- Исправление: `if (can(Rights.INCIDENT_MANAGE) && state.canAcknowledge)` и тест по образцу `AlertsScreen`.

**RV-12. Экспорт CSV: ошибка записи не обрабатывается, сообщение о сбое отчёта не доходит до экрана** [код; падение процесса — предп.]
- `console/core/ui/src/jvmMain/.../FileSaver.jvm.kt:17` — `writeBytes` без `try`, исключение вылетает внутри `LaunchedEffect` (`ObserveEffects`); `CF/reports/reports-ui/.../ReportsScreen.kt:46` — контейнер обрабатывает только `SaveCsv`, эффект `ShowMessage("Не удалось сформировать CSV")` (`ReportsViewModel.kt:119`) теряется; результат `save` (`false`) игнорируется.
- Сценарий: нет прав на каталог или диск заполнен → `IOException` убивает коллектор эффектов (вероятно, падает приложение); сервер вернул ошибку → пользователь не видит ничего. Тест «a failed export is reported with a message» проверяет только ViewModel.
- Исправление: `FileSaver.save` возвращает результат/ловит `IOException`; контейнер показывает `ShowMessage` (snackbar) и итог сохранения.

**RV-13. `core:common` экспортирует `shared:protocol` через `api` во все `-domain` и `-ui` модули** [код]
- `console/core/common/build.gradle.kts` — `api(projects.shared.protocol)` (ради `Rights.kt`); все `-domain` подключают `api(core.common)` → DTO REST на compile classpath у domain и ui. Границу держит только запрет импортов Konsist (`DOMAIN_BUILD_FORBIDDEN` смотрит прямые зависимости). Нарушение правила CLAUDE.md «domain без сериализации» на уровне графа модулей.
- Исправление: коды прав (`const val`) вынести в `shared:kernel` или подключать протокол через `implementation`; проверка Konsist/Gradle на транзитивные зависимости domain.

### Данные, правила, производительность

**RV-14. Правка рабочих часов или пояса ресторана не пересчитывает `desired` устройств** [код]
- `SD/restaurant/usecase/UpdateRestaurant.kt:31-67` — сохранение и аудит, пересчёта и публикации нет; при этом `SD/profile/Profiles.kt:85-86` вставляет `workHours`/`timezone` ресторана в публикуемый `desired`, агент берёт часы из тени (`AD/usecase/EvaluateThresholds.kt:34`).
- Сценарий: ресторан перешёл на круглосуточный режим → агенты живут со старыми часами до первой правки профиля своей области → ложные или пропущенные R-04; `GET /devices/{id}/desired/resolved` уже показывает новые часы.
- Исправление: при изменении часов/пояса — пересчёт области `restaurant/<id>` тем же механизмом, что в `UpdateProfile` (с учётом RV-16).

**RV-15. Оптимистичная блокировка профилей и правил не защищает от потери правки** [код]
- `SD/profile/usecase/UpdateProfile.kt:55-61` — версия читается обычным `find` без блокировки, затем безусловный `upsert` (`SDA/db/ExposedParamProfileRepository.kt:28-37`, `ON CONFLICT DO UPDATE`); изоляция READ COMMITTED (`SDA/db/Database.kt:28,51`). То же — `SD/rule/usecase/SaveAlertRule.kt:36,45` и `SDA/db/ExposedRuleRepositories.kt:48-50` (`UPDATE … WHERE id=?` без версии).
- Сценарий: два админа с `expectedVersion=3` → второй ждёт блокировку строки и перезаписывает правку первого; оба получают 200 и видят версию 4, 409 нет. Профиль глобального уровня — тысячи устройств.
- Исправление: `UPDATE … WHERE scope=? AND ref=? AND version=?` с проверкой числа строк (версия 0 — `INSERT` без `ON CONFLICT`), либо `SELECT … FOR UPDATE` при чтении версии; тест на параллельную запись.

**RV-16. Пересчёт профиля на 10 000 устройств — одна транзакция с блокировкой всех теней, останавливает ingest; публикация 10 000 retained синхронно в HTTP-запросе** [код; время — оценка]
- `SD/profile/usecase/UpdateProfile.kt:53-81`: на устройство ≈ 7 запросов (4 × `profiles.find`, `restaurants.findById` в `SD/profile/Profiles.kt:79-85`, `findForUpdate`, `updateDesired`) → ≈ 70 тыс. обращений, оценка 15–40 с; все `shadows` области под `FOR UPDATE` до commit.
- `SD/shadow/usecase/HandleReported.kt:28` тоже берёт `findForUpdate`, конвейер ingest последовательный (`SDA/ingest/IngestPipeline.kt:59-61`) → первый `reported` от устройства области блокирует приём всего (телеметрия, пробы, статусы) до конца пересчёта; `lock_timeout`/`statement_timeout` не заданы.
- После commit — 10 000 последовательных публикаций QoS 1 с ожиданием PUBACK в обработчике (`UpdateProfile.kt:76-81`, `SDA/mqtt/HiveMqPublisher.kt:88-89`), ещё ≈ 10–30 с, результат не проверяется. [предп.] Обрыв запроса клиентом → отмена корутины → часть устройств не получит новый `desired` → массовая R-12 через 10 мин.
- Исправление: слои читать один раз на пересчёт; пачки по ~500 отдельными транзакциями (или обновление одним SQL); публикацию — в фоновую задачу/outbox с параллелизмом, не привязанную к HTTP-запросу.

**RV-17. `GET /availability` по умолчанию (24 ч) считает перцентили по сырым пробам — цель ≤ 1 с на 10 000 недостижима** [оценка]
- `SD/availability/usecase/GetAvailability.kt:72` — окно по умолчанию 24 ч; `SD/availability/Availability.kt:68` — корзина 5 мин по сырым данным; `SDA/db/ExposedAvailabilityRepositories.kt:76-83` — `percentile_cont` с JOIN `devices`, без фильтра ресторана (scope отсекается в памяти).
- При 496 строк проб/с (`docs/experiments/load-10k.md`) — ≈ 14 млн строк на цель `api` за сутки; группировка ресторан × 288 корзин требует сортировки всего объёма; индекс `(target, ts)` только фильтрует. Путь «30 сут» через `probe_1h` ближе к цели, но не измерен (`D-backend.md:70`).
- Исправление: агрегат 5 мин с гистограммой (как `probe_1h`) или сырой путь только для окон ≤ 1–6 ч; фильтр scope — в SQL; замер в ДМ17.

**RV-18. R-11/R-12 видят только 1 000 самых новых активных тревог всех правил** [код]
- `SD/alert/usecase/EvaluateServerRules.kt:62-63` — `alerts.list(activeOnly, PageRequest.of(MAX))` по `opened_at DESC`, фильтр R-11/R-12 — после.
- Сценарий: сетевой инцидент даёт > 1 000 свежих R-01/R-05 → старая R-12 выпадает из выборки → не закрывается автоматически (стр. 71-72) и каждую минуту «открывается» заново: `insertIgnore` ничего не вставляет, но id попадает в `changed` → лишние события WS и пересчёты.
- Исправление: выбирать с фильтром `rule IN (R11, R12)` без лимита (отдельный запрос).

**RV-19. Недопустимый слой профиля принимается, если в его области нет активных устройств** [код]
- `SD/profile/usecase/UpdateProfile.kt:62-68` — `DesiredRules.validate` выполняется только внутри пересчёта по устройствам; `SD/provisioning/usecase/ProvisionDevice.kt:93` создаёт тень из `resolver.resolve(...).published` без проверки.
- Сценарий: профиль нового ресторана с недопустимым интервалом сохраняется (200) → первое зарегистрированное устройство получает неверный `desired` → любая следующая правка глобального профиля падает 422 по чужому слою.
- Исправление: валидировать результат слияния для «пустой» области (типового устройства каждой роли) и при регистрации устройства.

**RV-20. Continuous aggregates `WITH NO DATA` с окном обновления 7 сут: история старше 7 сут в `probe_1h`/`telemetry_1h` не материализуется** [код; поведение Timescale — по документации]
- `MIG/V10__timescale_caggs.sql:27,40,42-45` — `WITH NO DATA`, `start_offset => 7 days`; `refresh_continuous_aggregate` на историю нет ни в одной миграции.
- После первого обновления политикой отметка материализации сдвигается к `now − 1 h`, а корзины старше 7 сут остаются пустыми; real-time режим их не досчитывает. Данные практики, перенесённые `migrate_data`, и досылка агентом данных старше 7 сут в агрегаты не попадут; через 30 сут сырые удаляются — история потеряна.
- Следствие: доступность и отчёты за 8–30 сут на стенде пустые/занижены.
- Исправление: в V10 (она вне транзакции) — `CALL refresh_continuous_aggregate('probe_1h', NULL, now() - interval '1 hour')` и то же для `telemetry_1h`; `start_offset` ≥ максимального возраста досылки агента.

---

## Minor

### Доступ, сессии, аудит, команды (бэкенд)

| ID | Где | Суть и рекомендация |
|---|---|---|
| RV-21 | `SA/incident/IncidentRoutes.kt:69-80,106,129`, `SA/ws/RealtimeHub.kt:119` | `within()` для наблюдателя оставляет `suppressedAlerts` (по всем ресторанам) и `evidence.otherRestaurantsOk` — утечка масштаба соседних ресторанов (реш. 642). Пересчитывать по своим ресторанам или скрывать. [код] |
| RV-22 | `SD/auth/usecase/Logout.kt:34-45`, `SDA/db/UserRepositories.kt:87-101` | Выход по уже отозванному refresh пишет `auth.logout` и публикует `SessionsRevoked` (закрывает все WS пользователя), хотя `revokeFamily` ничего не изменил; `/auth/logout` без аутентификации. Аудит и событие — только при `revokeFamily > 0`; WS закрывать по семейству. [код] |
| RV-23 | `SA/access/AccessRouting.kt:47-60`, `EndpointAccessMatrixTest` | Матрица доступа проверяет только код ответа; что обработчик не выполнился после 403, держится на поведении Ktor 3.6.1. Добавить 1–2 проверки отсутствия побочного эффекта. [код] |
| RV-24 | реш. 643 | После выхода access JWT действует до 15 мин (REST и переподключение WS). Принятое решение; denylist по `jti`/версия сессий закроет вместе с RV-1/RV-2. [код] |
| RV-25 | `MIG/V5__access_audit.sql:32-40` | `command_confirmations` никогда не чистится (каждый 428 — строка навсегда). Очистка в тике `ExpireCommands`. [код] |
| RV-26 | `SD/command/Command.kt:66`, `shared/protocol/.../CommandTypes.kt:44`, `SA/command/CommandRoutes.kt:119` | Две копии списка опасных команд (428 и проверка права) без теста на равенство; расхождение даст support путь к опасной команде через 428. Тест в `server:api` или один источник. [код] |
| RV-27 | `SD/command/usecase/SendCommand.kt:76-77` | Отказы 412 (`used`/`mismatch`/`expired`) не пишутся в аудит (откатываются с транзакцией) — признаки повтора/подмены теряются. Отдельная транзакция, как `login_failed`. [код] |
| RV-28 | `SD/provisioning/usecase/ProvisionDevice.kt:84-99`, `IssueProvisioningTokens.kt:74` | Регистрация без CSR не пишется в аудит; у выпуска кодов `objectId = null` — цепочку «кто выпустил код → какое устройство» не восстановить. [код] |
| RV-29 | `SaveAlertRule.kt:46`, `DeleteAlertRule.kt:21`, `UpdateProfile.kt:72`, `SendCommand.kt:96`, `SendGroupCommand.kt:121` | Неполные `details` аудита: у правил пусто, у профиля нет `layer.removed`, у команд нет `params` (для `install_update` не видно URL/sha256; реш. 649). [код] |
| RV-30 | `SD/command/Confirmations.kt:63-64` | `command.confirm_request` пишется с `objectType=command`, `objectId="device:<id>"` — фильтр `objectType=device&objectId=<id>` их не находит. [код] |
| RV-31 | `SD/command/usecase/SendGroupCommand.kt:108-109` | Лимит 1 000 адресатов применяется до отсева выведенных; broadcast получат и устройства вне снимка (их ответы отбрасываются, `HandleCommandResult.kt:23`); нет ключа идемпотентности — двойная отправка безопасной групповой даёт две группы. [код] |
| RV-32 | `MIG/V5__access_audit.sql:29` | Неизменяемость `audit_log` — только соглашение (нет `REVOKE UPDATE, DELETE`/триггера); фильтр `user` ищет по `login`, индекс — по `user_id`. [код] |
| RV-33 | `ShadowAndCommandRepositoriesTest.kt:200` | Нет теста на Postgres для двух параллельных погашений одного токена (логика `FOR UPDATE` верна, тест только последовательный). [код] |
| RV-34 | `SD/auth/usecase/Login.kt:50` | `login_failed` хранит введённый логин (≤ 64 симв.) — пароль, введённый в поле логина, попадёт в аудит, видимый support. Принятая практика; можно маскировать. [код] |
| RV-35 | `SD/command/Command.kt:156-158` | KDoc `failUnfinished` стоит над `listByGroup`. [код] |

### mTLS, DynSec, развёртывание

| ID | Где | Суть и рекомендация |
|---|---|---|
| RV-36 | `SD/provisioning/usecase/SyncBrokerAccounts.kt:31-42` | `dynsec-sync` только добавляет роль/отключает клиента: после потери тома `mosquitto-data` учётки не восстановить (нужна перерегистрация), после восстановления БД из дампа «лишние» клиенты DynSec остаются рабочими. Отчёт `listClients` и `--disable-unknown`. [код] |
| RV-37 | `SDA/security/BouncyCastleCertificateAuthority.kt:88-94,123-134` | Ловятся только `IOException`/`IllegalArgumentException` — кривой ASN.1 может дать 500 вместо 400 [предп.]; `fromPem` не сверяет ключ с сертификатом CA и не ограничивает `notAfter` листа сроком CA. [код] |
| RV-38 | `SDA/mqtt/HiveMqClient.kt:181-182` | `dynsec-sync` наследует `cleanStart(false)` и `sessionExpiry` — после исправления известного дефекта (b) останется висящая сессия. [код] |
| RV-39 | `deploy/mosquitto/dynsec-roles.sh:45-48` | Учётка `backend` имеет `$CONTROL/dynamic-security/#` — утечка её пароля = полный контроль брокера. По замыслу FR-BR-04; записать как принятый риск. [код] |
| RV-40 | `SD/provisioning/usecase/ProvisionDevice.kt:119-122` | Компенсация `createClient` срабатывает только на исключение, не на `Failure` (таймаут ответа DynSec) → остаются включённые клиенты со случайным паролем. [код] |
| RV-41 | `deploy/docker-compose.vps.yml:77,111,159`, `deploy/vps/deploy.sh:58` | Путь ключа CA переопределяется `RF_DEVICE_CA_KEY` (нет в `.env.example`), а сертификат CA и проверка `deploy.sh` — по фиксированному пути; при переопределении ключ и сертификат разойдутся. [код] |
| RV-42 | `.github/workflows/deploy.yml:24-40,30,32,37,77,82` | Actions закреплены по мажорному тегу, не по SHA; `checkout` без `persist-credentials: false` (токен в `.git/config` при сборке Gradle в job с `packages: write`); деплой по изменяемому тегу образа, не digest; `DIR` без кавычек в удалённой команде. [код] |
| RV-43 | `deploy/vps/nginx-vps.conf` | Нет `ssl_ciphers` (CBC-наборы в TLS 1.2), нет `limit_req`/`limit_conn`, HSTS `includeSubDomains`, `/health` публичен. [код] |
| RV-44 | `deploy/docker-compose.vps.yml:118-137` | Контейнер `pg-backup` от root без `read_only`, `cap_drop`, `no-new-privileges`; дампы не шифруются и лежат на том же хосте. [код] |
| RV-45 | `deploy/vps/firewall.md` | Правила только `iptables` (`DOCKER-USER`); при включённом IPv6 в Docker `ip6tables` не настроен. [предп.] |
| RV-46 | `deploy/test-security.sh`, `deploy/vps/README.md` §6 | На VPS: `--cacert` CA стенда заменяет системные корни (Let's Encrypt не пройдёт) [предп.]; читает `out/admin-password` стенда, а не `vps/out`; оставляет выведенное тестовое устройство; негативные проверки по широкому регэкспу `refused()` (`:55`, содержит `error`) — проверять конкретный код (135/ошибка TLS). [код] |

### Агент

| ID | Где | Суть и рекомендация |
|---|---|---|
| RV-47 | `AGD/deviceadmin/LockTaskAllowlist.kt:16,19`, `AD/kiosk/KioskPolicy.kt:41`, `ApplyDesiredShadow.kt:72-81` | `allowedApps` и пакет `lock_task` проверяются только на формат — admin может добавить Settings/packageinstaller (выход из киоска); `add()` не убирает пакет при сбое `start`. Запрет системных пакетов или предупреждение в `reported.errors`. [код] |
| RV-48 | `SetupViewModel.onQrScanned`, `shared/protocol/.../ProvisioningQr.kt:52-56`, `agent/app/.../di/AppModule.kt:81-87` | Злой QR (`api=https://evil.example` с валидным публичным сертификатом) перерегистрирует устройство без подтверждения: код гасится на чужом сервере, при другом `deviceId` стираются тень, outbox, журнал. MQTT не перехватывается (CA флота), но устройство выпадает из флота. Показ хоста и подтверждение; allowlist доменов в release. [код] |
| RV-49 | `AGD/credentials/CredentialCodec.kt:87-92,98-107` | `readMtls` отвергает PEM > 64 КиБ, а запись не проверяет → учётка сохранится и при чтении будет стёрта (`MALFORMED`). Проверять предел при разборе ответа и `encode`. [код] |
| RV-50 | `AD/usecase/RenewCertificate.kt:50,72`, `AD/usecase/Provision.kt:61-69` | Гонки регистрации и продления: продление сохраняет копию учётки, прочитанную до сетевого вызова; оба выбирают «свободный» слот независимо; при сбое чтения учётки `Provision.newKey` берёт слот A. Общий замок, перечитывание перед `save`. [код] |
| RV-51 | `AGD/mqtt/HiveMqLink.kt:189-203` | При автопереподключении внутри одного link листенер пересчитывается, а транспорт нет — с истёкшим сертификатом продолжаются попытки на mTLS-порт. [предп.] |
| RV-52 | `agent/app/build.gradle.kts` (`generate<Variant>FleetTrust`) | Release без `-Prf.fleetCaPath` (или с опечаткой пути) собирается молча с пустым CA (в рантайме fail closed `ca_missing`). Падать сборке `assembleRelease`/`bundleRelease`. [код] |
| RV-53 | `AGD/outbox/JsonTelemetryAggregator.kt:34-47`, `TelemetryCompactor.kt:24` | Повторная свёртка часа считает свёрнутую запись за один образец (неверные средние и `samples`); при буфере > 80 % каждый тик читает до 10 000 записей (`peek(size)`). [код] |
| RV-54 | `RefreshDeviceOwnerMode`, `ApplyDesiredShadow` | Без общего замка при старте возможны два `startLockTask` подряд. [предп.] |

### Консоль

| ID | Где | Суть и рекомендация |
|---|---|---|
| RV-55 | `CF/commands/commands-ui/.../group/GroupCommandsViewModel.kt:80-82`, `GroupReducer.kt:12` | Опрос прогресса групповой команды не отменяется при новой отправке; `Progress` чужой группы перезаписывает состояние. Хранить `Job`, игнорировать чужой `id`. [код] |
| RV-56 | `CF/profiles/profiles-ui/.../editor/EditorReducer.kt:12`, `CF/rules/rules-ui/.../details/DetailsReducer.kt:13` | `Conflict`/`Saved` → `load()` → `LoadFailed` не сбрасывает `saving` — кнопка «Сохранить» зависает. [код] |
| RV-57 | `CF/rules/rules-ui/.../details/RuleDetailsViewModel.kt:95-103` | Удаление переопределения правила без флага занятости — двойной клик → два `DELETE`, второй 404 показывается ошибкой. [код] |
| RV-58 | `console/core/network/.../ApiCall.kt:38`, `RestaurantEditing.kt:69`, `CardUiStateMapper.kt:83` | Серверная ошибка поля ресторана показывается сырым английским `message`; `ApiErrorDto.reason` теряется. [код] |
| RV-59 | `console/root/.../DesktopMainContent.kt:56-57` | Desktop без ответа `/me` — «Нет доступных разделов» без «Повторить»/«Выйти» (выход только на «Обзоре»). [код] |
| RV-60 | `console/core/ui/src/jvmMain/.../SensitiveCopy.jvm.kt:12` | Код провижининга не удаляется из буфера обмена Desktop после истечения TTL. [код] |
| RV-61 | `console/root/.../di/ScreenFactories.kt`, `GroupMvi.confirmName` | Карточка ресторана, открытая из отчётов/аудита, не имеет названия — для опасной групповой команды требуется ввести id. [код] |
| RV-62 | `RestaurantCardViewModel.kt:47` | После создания ресторана `restaurantId` ViewModel остаётся `null`: «Обновить» не работает, блок групповых команд не появляется до повторного открытия. [код] |
| RV-63 | `ProvisioningUiStateMapper` | Поиск может скрыть выбранный ресторан; код выдаётся для невидимого в списке ресторана. [код] |
| RV-64 | `console/app-desktop/src/test/.../DesktopTest.kt:130-133` | Тест `support sees seven` использует набор прав наблюдателя (у support по `AccessPolicy` 10 разделов) — вводит в заблуждение. [код] |
| RV-65 | консоль, `Confirmation.expiresAt` | Срок токена подтверждения не используется: нет таймера, диалог не закрывается сам, пользователь узнаёт об истечении по 412. [код] |
| RV-66 | `console/app-desktop/.../SnapshotTour.kt:108-113` | Нажатия по фиксированным координатам в реальной учётке стенда могут попасть в действие (экспорт → `FileDialog` в headless). Best effort по реш. 684. [предп.] |
| RV-67 | `FileSaver.jvm.kt:9` | `FileDialog(null as Frame?)` без родителя может открыться позади главного окна. [предп.] |

### Данные и производительность

| ID | Где | Суть и рекомендация |
|---|---|---|
| RV-68 | `MIG/V10__timescale_caggs.sql`, `MIG/V9__timescale.sql` | V10 нетранзакционная и без `IF NOT EXISTS`/`if_not_exists => true` — после частичного сбоя нужны ручная очистка и `flyway repair`. Образ Timescale зафиксирован везде — допустимо. [код] |
| RV-69 | `MIG/V10__timescale_caggs.sql:29-40` | `telemetry_1h` нигде не читается, но обновляется каждые 30 мин и хранится год (≈ 87,6 млн строк/год при 10 000). [код] |
| RV-70 | `SD/profile/usecase/GetAppliedReport.kt:28-41`, `SA/profile/ProfileRoutes.kt:110` | «X из Y»: N+1 (10 000 × `shadows.find` с разбором JSON), `pending` без пагинации — секунды и мегабайты ответа. [оценка] |
| RV-71 | `UpdateProfile.kt:61→92`, `SD/shadow/usecase/UpdateDesired.kt:63→101` | Обратный порядок блокировок (профиль→тень vs тень→профиль) для `device/D` — редкая взаимоблокировка 40P01 → вероятно 500. [код] |
| RV-72 | `SD/alert/usecase/MatureConditions.kt:46-53` | O(S×N) на тик и 3 запроса на каждое несозревшее условие раз в 15 с — заметно при глобальном отказе с `durationSec > 0`. Утечек состояния нет. [оценка] |
| RV-73 | `SD/alert/usecase/EvaluateServerRules.kt:94,123` | Каждую минуту в память грузятся все тени и `device_apps`; R-12 не учитывает статус устройства — после правки профиля откроется у всех офлайн/не подключавшихся; колонка `delta_since` не используется. [код] |
| RV-74 | `SDA/ingest/DeviceMessageDecoder.kt:147`, `SDA/db/ExposedRuleRepositories.kt:89` | Дубликат `pkg` в `apps` телеметрии роняет `batchUpsert` («ON CONFLICT … cannot affect row a second time») — пачка откатывается, сообщение уходит в poison; пропавшие из снимка пакеты не удаляются из `device_apps`. `distinctBy` как у проб (стр. 155). [код] |
| RV-75 | `SDA/db/ExposedAvailabilityRepositories.kt:150-160` | Устройства `transport=poll` без `device_sessions` в отчётах всегда «офлайн всё окно» → попадают в «проблемные». [код] |
| RV-76 | `SD/availability/usecase/GetAvailability.kt:57`, `SD/report/usecase/BuildBackendReport.kt:41-44` | Инциденты молча обрезаются до 1 000 — на окне до 366 сут счётчики занижены. [код] |
| RV-77 | `SD/report/CsvWriter.kt:36,60` | Защита от формул смотрит только первый символ: ведущие пробелы, полноширинный `＝` не покрыты. Риск низкий. [предп.] |
| RV-78 | `api`/`data`/`app` (нет обработки `23505`) | Гонка на UNIQUE (одновременное создание ресторана с одним кодом или переопределения правила) даёт 500 вместо 409. [код; итог — предп.] |

---

## Подтверждённые известные дефекты (из отчёта потока C, реш. 710, 716, 721)

**KD-1. `migrate` в `deploy/docker-compose.yml` падает при включённом mTLS** — подтверждено, затронут и `seed`.
- `deploy/docker-compose.yml:22` — `RF_PROVISIONING_MTLSPORT` в якоре `x-backend` наследуют `migrate` (`:109-116`) и `seed` (`:153-163`) без секрета `device-ca-key` и `/certs/device-ca.crt`.
- `server/app/.../Main.kt:126-127` — `withDatabase` → `RuntimeConfig.forDatabaseOnly` (используют `migrate` `:57`, `seed` `:64`, `user` `:77`) → `RuntimeConfig.kt:74-75,99-101` читает CA при заданном порту → `SecretFiles.read` бросает исключение.
- Сценарий: `docker compose --profile dev up -d --wait` → `migrate` падает → `backend` не стартует (`depends_on: service_completed_successfully`, `:141-142`) — стенд Д целиком не поднимается.
- Уточнение: обход в `deploy/docker-compose.vps.yml:71-81,100-115` монтирует ключ CA в `migrate` и `admin-init`, а через `run backend` ключ получают и `dynsec-sync`, `user` — нарушен инвариант «ключ CA только у backend» (`docker-compose.yml:126`). Исправление: `forDatabaseOnly` не строит `deviceCa`, CA нужен только `forServe`; затем убрать монтирование ключа из одноразовых сервисов VPS-профиля.

**KD-2. `dynsec-sync` не подключается** — подтверждено.
- `RuntimeConfig.kt:69-71` — `clientId = "${clientId}-sync"` (`backend-sync`) при логине/пароле `backend` (`application.yaml:16-18`); клиент DynSec `backend` привязан `-i backend` (`deploy/vps/dynsec-prod.sh:56`, `deploy/mosquitto/dynsec-dev.sh:98`) → `not authorised`, `automaticReconnect` (`HiveMqClient.kt:62-65`) повторяет бесконечно; `deploy/vps/deploy.sh:104-119` ограничивает шаг 90 с и даёт WARN — на VPS сверка не работает никогда.
- Исправление: отдельный клиент DynSec `backend-sync` со своим паролем и ролью только на `$CONTROL/dynamic-security/#`; привязку `-i backend` не снимать. См. также RV-38.

**KD-3. `test-security.sh` пишет неверный файл опций** — подтверждено.
- `deploy/test-security.sh:95` пишет `username …`/`password …` вместо `-u …`/`-P …`; используется в `:99,105,116,123,130,132`. Шаг 3 падает на первой позитивной проверке (`:99-100`) — ACL (шаг 4) и отзыв (шаг 5) не выполняются.
- Уточнение: негативные проверки (`:102-104,116-118,130-134`) засчитываются по регэкспу `refused()` (`:55`, содержит `error`) — при сломанном логине они бы «проходили» без проверки отзыва (см. RV-46).

**KD-4. Нет сжатия гипертаблиц TimescaleDB (рост ≈ 41 ГиБ/сутки при 10 000)** — подтверждено.
- `MIG/V9__timescale.sql:9-17` — только `create_hypertable` и `add_retention_policy` (30 сут, четыре гипертаблицы); `compress` нигде в `*.sql`/`*.kt`/`*.yml` нет. Ретенция есть, но установившийся объём без сжатия ≈ 30 × 41 ГиБ ≈ 1,2 ТиБ — диск VPS 40–80 ГБ заполняется за 1–2 суток.
- Агрегаты хранятся 1 год (`V10:47-48`), окно обновления 7 сут < 30 сут — удаление сырых чанков агрегаты не задевает (но см. RV-20).
- Исправление: `ALTER TABLE … SET (timescaledb.compress, compress_segmentby = 'device_id')` + `add_compression_policy` (1–2 сут) для `telemetry`/`probe_results`/`events`; рассмотреть отказ от полного `payload jsonb` телеметрии рядом с колонками.

**KD-5. `aggregated`/`samples` в свёрнутой телеметрии вне контракта `TelemetryDto`** — подтверждено.
- `AGD/outbox/JsonTelemetryAggregator.kt:46` (константы `:60-61`) дописывает поля в JSON; в `shared/protocol/.../dto/TelemetryDto.kt` их нет; сервер пропускает через `ignoreUnknownKeys` (`RfJson.kt:12`) — свёрнутые записи неотличимы от обычных в БД и отчётах.
- Исправление (заявка A, реш. 710): `TelemetryDto.aggregated: Boolean = false`, `samples: Int? = null`, фикстура `telemetry-aggregated.json`.

---

## Что проверено и в порядке

- **Доступ.** Все пользовательские маршруты и `/ws` под `authenticate`, у каждого `permitted(...)` (кроме `/me`); `EndpointAccessMatrixTest` сверяет полный список маршрутов с `AccessPolicy`. Опасные команды и `DELETE /devices/{id}` — только admin; тип команды проверяется регэкспом `^[a-z]…`.
- **BOLA.** `accessibleDevice` на всех путях `/devices/{id}/…`; `GET /commands/{cmdId}`, `GET /incidents/{id}`, `GET /restaurants/{id}` — 404, одинаковый для чужого и несуществующего. Фильтры `/devices`, `/alerts`, summary, availability, три отчёта (JSON и CSV) накладывают scope через AND; пустой scope → `inList(∅)` = FALSE, не «всё». Аудит наблюдателю недоступен.
- **WS.** JWT только из заголовка, закрытие 4401 по `exp`, подписка на чужое устройство игнорируется, все типы событий фильтруются по scope (кроме недостатков RV-1, RV-21).
- **Подтверждение.** Токен 256 бит `SecureRandom`, в БД только SHA-256, привязка к `userId`, цели, типу и параметрам, TTL 120 с, одноразовость; гонка закрыта `SELECT … FOR UPDATE`; хранение в БД (переживает рестарт); ответ 428 `no-store`, токен маскируется в логах и `toString`. Списки опасных команд бэкенда, протокола и консоли сейчас совпадают.
- **Аудит.** Запись в той же транзакции, что изменение (кроме `login_failed` — намеренно); секретов нет (коды, токены, пароли, хэши, PEM — у сертификата только serial и notAfter); фильтры параметризованы, `limit ≤ 1000`.
- **CA и CSR.** Только EC P-256, подпись CSR проверяется, subject принудительно `CN=deviceId`, CSR-расширения не копируются, `CA:FALSE`, `clientAuth`, серийный номер 128 бит, 90 сут; чужой `deviceId` получить нельзя (ID генерирует сервер, продление под Basic устройства, выведенное → 410). `make-ca.sh` — `umask 077`, ключи 600; в git только скрипты, `.gitignore` покрывает `deploy/certs/out/`, `deploy/out/`, `deploy/.env`, `deploy/vps/.env`, `deploy/vps/out/`.
- **Mosquitto/DynSec.** `allow_anonymous false`, 1883 нет; 8884 — `require_certificate` + пароль DynSec (`use_identity_as_username false`); default deny, устройство только `rf/v1/dev/%u/…`, роль ресторана — только подписка на broadcast; VPS публикует только 443 и 8883→8884.
- **Секреты деплоя.** `.env.example` — заглушки; в compose только `secrets`-файлы; seed на VPS не запускается; пароли через stdin/файлы 600; workflow по тегу `v*`, `${{ }}` только через `env:`, SSH-ключ и `known_hosts` из секретов окружения `vps` с ревьюерами, `StrictHostKeyChecking=yes`; nginx TLS 1.2+, HSTS, только `/api/`, WS, `/health`; `restore-check.sh` в контейнере `--network none`.
- **Агент.** DO-команды проверяют режим до действия (и повторно в `DpmDeviceAdmin`); broadcast — `deviceId` из своих топиков, фильтр роли, тот же `ExecuteCommand`; URL киоска строго `https://`; `install_update` — только `watchedApps`, SHA-256, https, ≤ 200 МБ, приватный каталог; `DevConfigReceiver`/`DEV_PROVISION_QR` только в `src/debug`, `verify*NoDebugSurface` покрывает `staging`; MQTT доверяет только CA флота (fail closed); учётка — AES-GCM с ключом в AndroidKeyStore; `agent/domain` без Android, сериализации, Koin; Kover исключает только `di` и Composable сканера.
- **Консоль.** `-domain` модули без Ktor/Koin/Compose по импортам (но см. RV-13); MVI-reducer'ы чистые; `ServerAddress` только https; токены Desktop в памяти; лог только debug Android, без `Authorization`/`X-RF-Confirm`; WS-токен в заголовке; 428 → диалог → `X-RF-Confirm`, двойной клик закрыт; код ресторана неизменяем после создания, валидация в domain; `SnapshotTour` только с `-Drf.devTools=true` через настоящий вход; Kover-исключения обоснованы, новых `@Ignore` и тестов без проверок нет.
- **Данные.** `migrate_data => true` на всех гипертаблицах; PK `telemetry`/`probe_results` уже содержат время — `ON CONFLICT DO NOTHING` ingest работает; SQL параметризован; CSV — RFC 4180, `;`, BOM, `Content-Disposition` из констант, окно ≤ 366 сут; `WorkSchedule` — полночь, `24:00`, DST через `ZoneId`; валидатор правил полный.
- **Симулятор и `tools/load`.** Подписка на broadcast с фильтром роли, `run-load.sh` — `umask 077`, проверка имени сценария, лимит провижининга возвращается в `trap`.

## Не проверено

Поведение на живом стенде (всё — ДМ17): рукопожатие AndroidKeyStore → Mosquitto (RV-8), права секретов на Linux (RV-6), время `availability` и пересчёта профиля на 10 000 (RV-16, RV-17), обрыв сессий при `disableClient`, Postgres-тесты репозиториев и `RealtimeScopeTest` — корректность выведена из кода.
