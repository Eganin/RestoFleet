# Handoff — точка входа для любой сессии

> Новая сессия или агент: прочитай этот файл, затем `CLAUDE.md`, план текущего этапа (ссылка ниже) и только свой раздел в нём. Блок «Текущее состояние» перезаписывается после каждой задачи, «Журнал» — дополняется.

## Текущее состояние

- **Этап:** диплом (Д) **закрыт в ветке `stage/3-diploma`, кроме финала записки** (ДМ19b.5, 05.12.2026).
  - Отчёт этапа — `docs/reports/3-diploma/README.md`: вехи → коммиты, метрики, приёмка, не проверено, направления развития.
  - Итог прогона — `swarm-report/diploma-2026-12-05.md`.
  - ТЗ — v0.6.
  - Спецификация — `docs/stages/3-diploma.md`: разд. 5 отмечен, оговорки в разд. 7.
  - План — `docs/superpowers/plans/2026-11-23-diploma.md`: ДМ1–ДМ13 и ДМ15–ДМ18 — `[x]`.
  - Rulings — `docs/reports/3-diploma/decisions.md`, 600–803.
- **Ветки:**
  - основная копия — `stage/3-diploma`, последний кодовый коммит `006172d`, после него только документы;
  - worktree B и C удалены;
  - worktree D — `../RestoFleet-wt-thesis`, ветка `stage/3-diploma-thesis`: записка, акт, руководство, сокращённое ТЗ, слайды, доклад; ДМ14, ДМ19a, ДМ19b.1–19b.4 отмечены `[x]` там (реш. 801);
  - временная ветка `worktree-agent-ad4fefe235c6155f0` (исправления агента и консоли ДМ18) слита `21c07d0`, её можно удалить.
- **Дальше (оркестратор):**
  1. Слить `stage/3-diploma-thesis` в `stage/3-diploma` (`--no-ff`). Ожидаемые конфликты — нет: D правит только свои файлы и раздел D в `decisions.md`; план и отчёт этапа в этом коммите меняются в других местах.
  2. Сверить приложение А записки с ТЗ v0.6.
  3. Отметить 19b.5 в плане, удалить worktree D.
  4. Дописать финал записки в отчёте этапа (раздел «Пользователю», п. 1).
- **Метрики:**
  - гейт rc=0 на `006172d`;
  - 2 886 тестов, падений 0;
  - покрытие строк 96,12 % (`koverXmlReportCi` на `237b61e`);
  - миграции V1–V13;
  - `test-backend.sh` 31/31, `test-security.sh` 9/9.
- **Приёмка разд. 7:**
  - S1–S9 ✅ (S2 с оговоркой);
  - рестораны в Desktop + аудит ✅;
  - 10 000 устройств ✅ (VPS-подобный профиль, 12 мин);
  - агент 35 МиБ / ≈ 10,2 МБ/сутки ✅;
  - «на VPS» ⚠️ — VPS не арендован (реш. 601).
- **Пользователю:**
  - заглушки предприятия и `[[TODO проверить]]` в записке, титул, вёрстка в Word;
  - VPS по `deploy/vps/README.md` (диск ≥ 100–150 ГБ для 10 000);
  - планшет (MVP-B) и камера QR — до защиты;
  - merge в `main`, тег `diploma`, push — после скана истории на секреты.
- **Блокеры:** нет.
- **Как поднять:**
  - стенд разработки: `cd deploy && ./prepare-stand.sh && docker compose --profile dev up -d --wait && ./test-backend.sh` (`deploy/README.md`);
  - VPS-подобный профиль: `deploy/vps/local-vps.sh up --with-test-tools`, проверки — `local-vps.sh test backend|security` (`deploy/vps/README.md`);
  - Desktop-консоль: `./gradlew :console:app-desktop:run -Prf.server=https://<стенд> -Prf.standCa=<ca.pem>`;
  - для сборки нужен `local.properties` с `sdk.dir`; замок полного гейта — `/tmp/rf-gate.lock`.

## Старт этапа К — что нужно знать новой сессии

### Порядок чтения
1. Этот раздел.
2. `CLAUDE.md`.
3. `docs/architecture.md`, разд. 1–10 и 12.
4. `docs/stages/1-coursework.md` — объём, задачи К1–К4, приёмка S1/S2′/S4/S5/S7′.
5. По ссылкам из файла этапа: `TZ_RestoFleet.md` v0.3 (разд. 7 — протокол, 13.2 — эксперимент, 16.3 — записка), `docs/stages/0-mvp-feasibility.md` (что ✅/⚠️, что не реализуется) и `docs/reports/0-mvp/decisions.md` (решения 1–187).

Обзор MVP для людей: `swarm-report/mvp-a-explainer-2026-11-11.html` и `mvp-a-use-cases-2026-11-11.html` (22 сценария).

### Что из К уже сделано в MVP-A — не переделывать, а доводить
| Пункт К | Состояние после MVP-A | Где |
|---|---|---|
| К1 `shared:protocol` | **Готово в КМ1** (11.11): финальные DTO, REST DTO (`rest/`), 39 фикстур, аудит — `K1.md` | `shared/protocol`, `docs/protocol/fixtures` |
| К1 `shared:shadow`, `shared:probes` | **Готово в КМ1** (11.11); агент на них с КМ3 (`RunProbes`, `ApplyDesiredShadow`) | `shared/shadow`, `shared/probes` |
| К2 MQTT-сессия | **Есть:**<ul><li>LWT с `connId`, `cleanStart=false`, Session Expiry 24 ч, keepalive 30 с;</li><li>повтор 1…120 с, `auth_failed` 15→60 мин, `session_taken_over` 5 мин;</li><li>пиннинг CA стенда (только debug)</li></ul> | `agent/data/.../mqtt` (`MqttBrokerSession`, `HiveMqLink`, `MqttSessionConfigFactory` в `MqttSessionConfig.kt`, `ReconnectBackoff`, `SessionSupervisor`) |
| К2 outbox на Room | **Есть.** 10 000 записей, приоритеты, пачки по 50, удаление окончательных отказов PUBACK | `agent/data/.../outbox` (Room), `agent/domain/.../usecase/PublishOrBuffer`, `FlushOutbox` |
| К2 Keystore (FR-AG-12) | **Есть.** AES-GCM; временный сбой учётку не стирает | `KeystoreCredentialStore` |
| К2 провижининг по коду (FR-AG-10) | **Готово в КМ3:** `Provision` + `OkHttpProvisioningApi`, мастер, debug `DEV_PROVISION` (adb) | `agent/*/provisioning`, `usecase/Provision` |
| К2 use cases агента | **Готово в КМ3:** + `RunProbes` (up/down), `EvaluateThresholds`, `Provision`, `run_probe`/`collect_diagnostics`, досылка по сигналу | `agent/domain` |
| К2 мастер и экран статуса | **Готово в КМ3** (MVI, навигация «нет учётки → мастер, есть → статус»); ночной прогон на эмуляторе — КМ5 | `agent/presentation/{root,setup,status}` |
| К3 брокер | **Есть.** Роль `device` с ACL по `%u` и направлениям, `clientid = deviceId`, persistence; с КМ2a — роль `backend-service` и учётка `backend` (`dynsec-roles.sh`); `test-dynsec-dev.sh` 22/22 (КМ5: пароли DynSec — файлы опций, R-10); пределы `max_packet_size`, `max_queued_*`, `memory_limit` (КМ5) | `deploy/mosquitto` |
| К3 бэкенд `server:*` | **Готово в КМ2 (11.11):** `server:domain`, `server:data`, `server:api` (REST + Swagger), `server:app` (CLI, Koin, образ); стенд в compose (`postgres`, `backend`, `migrate`, `seed`, `toxiproxy`); `test-backend.sh` 18/18. Контракт для КМ3/КМ4 — `K2.md` | `server/*`, `deploy/` |
| К4 симулятор | **Готово в КМ4** (12.11): симулятор, эксперимент на N = 100 / 1 000 / 5 000; после ревью КМ5 — серия 2 (окно 600 с), результаты — `docs/experiments/results.md`, отчёт `K4.md` | `server/simulator`, `tools/experiments`, `docs/experiments` |

### Что решить в начале К (с пользователем или через Ruling в журнале плана)
1. **Пороги (FR-AG-40/41).** По ТЗ и `1-coursework.md` 4.3 их проверяет агент (`EvaluateThresholds`, этап К). KDoc `DesiredShadow` в MVP говорит обратное: «агент сам не применяет, проверяет бэкенд». Привести код к ТЗ.
2. **Задержка событий до 60 с при живой связи** (наблюдение 11.11, DO-прогон). `PublishOrBuffer` шлёт сразу, только если outbox пуст, иначе ставит в очередь, а досылка идёт при подключении и раз в 60 с (`SessionSupervisor.DEFAULT_FLUSH_INTERVAL_MS`). Решить: досылать сразу, как только очередь опустела или пришло новое сообщение.
3. **Двойные `package_changed`.** На одно удаление или обновление приходит два события. Решить, где дедуплицировать: в агенте или в `IngestBatch`.
4. **`seq` телеметрии сбрасывается** при перезапуске агента, а `bootId` есть только в `status`. Ключ дедупликации и порядка для ingest — вместе с OQ-2 (ТЗ v0.3).
5. **OQ-1:** `expiresAt` сравнивается с часами устройства. При уходе часов вперёд больше чем на 5 мин все команды получают `expired`.
6. **Курсовая без UI консоли** — согласовать с преподавателем (риск из `1-coursework.md`). Запасной вариант — 2 экрана за ≈ 2 дня.
7. **Не проверено в MVP-A и нужно К2:** сторож L3, ночной прогон L1 (экран эмулятора не засыпает как у планшета). RS1/RS2 ⚠️ — release-замер можно сделать на эмуляторе раньше MVP-B.
8. **Матрица R12:** стоит ⚠️ («событий не было»), но в DO-прогоне 11.11 события `package_changed` пришли. Обновить при следующей правке матрицы.

### Инструменты
- **Гейт перед каждым коммитом:** `./gradlew build detekt koverVerifyCi :konsist-tests:test --continue` → rc=0. **Нужен запущенный Docker** (Testcontainers `server:data` и `server:app`: образы `timescale/timescaledb:2.31.0-pg17`, `eclipse-mosquitto:2.1.2-alpine`). Холодная сборка ≈ 7 мин, тёплая — 2–5 мин. ≈ 1 870 тестов, покрытие строк 96,3 %. Покрытие по пакетам — `./gradlew koverXmlReportCi` → `build/reports/kover/reportCi.xml` (гейт его не пересобирает). Агенту-исполнителю: гейт запускать **фоновой** командой — в «переднем» режиме инструмента тесты с Robolectric/MockK падают на self-attach ByteBuddy (окружение, не код); если KSP Room потерял `agent/data/build/generated/ksp/debug` — `./gradlew :agent:data:kspDebugKotlin --rerun`.
- **Стенд:** `deploy/README.md`. Проверки: `./test-backend.sh` (20), `./test-stand.sh`, `mosquitto/test-dynsec-dev.sh` (22/22), `certs/test-make-ca.sh`. `test-backend.sh` и `test-stand.sh` перезапускают mosquitto — агенты на эмуляторе переподключатся.
- **Эмуляторы:** `tools/emulators/run-matrix.sh rf-api36 36 [--window]` и `run-matrix.sh rf-api36-do 36 --do [--window]`. Весь MQTT-обмен прогона пишется в `logs/run-matrix/` (вне git). Подробности — `tools/emulators/README.md`.
- **Оператор вручную:** функция `O() { docker compose exec -T -e XDG_CONFIG_HOME=/tmp/rfopt mosquitto "$@"; }`. Форма `$O` в zsh (оболочка пользователя) не работает. Отправка команды одной строкой (`rfcmd`) — в `mvp-a-use-cases-2026-11-11.html`, раздел «Подготовка».
- **Версии:** Kotlin 2.4.21, **AGP 9.3.1** (Android Studio пользователя поддерживает не выше; после обновления Studio можно вернуть 9.5.x, решение 187), Gradle 9.8.2, compileSdk 37, targetSdk 36, minSdk 26.

### Правила (подробно — `CLAUDE.md`, `docs/plan.md` и память проекта)
- **Код:** весь на Kotlin, Clean Architecture (domain без Android, Ktor, Exposed, сериализации и Koin), Koin только через конструктор, в том числе в Ktor. Без convention-плагинов: версии и SDK-уровни — в `gradle/libs.versions.toml`. Presentation — MVI по канону.
- **Тесты:** TDD, JUnit 4 + **Truth**, MockK. Kover: domain и data ≥ 90 %, проект ≥ 80 %. Требования с ❌ в матрице не реализуются (в MVP-A ❌ нет).
- **Git:**
  - ветка на этап (`stage/1-coursework`);
  - коммит только после гейта rc=0;
  - **без трейлеров `Co-Authored-By` и `Generated with`**;
  - не сливать в `main`, не ставить теги, не пушить без явной просьбы.
- **Секреты:**
  - не выводить и не коммитить `deploy/.env`, `deploy/out/`, `deploy/certs/out/`, `deploy/apk/`;
  - пароли передавать только через файлы и stdin, не через argv, echo или grep;
  - проверка утечки — только числом: `grep -cFf <файл шаблонов 600>`.

  Репозиторий на GitHub публичный (`Eganin/RetroFleet`).
- **Эмулятор в сессии агента:**
  - только свои AVD `rf-api36` и `rf-api36-do`;
  - запуск только `-no-window -no-audio -no-boot-anim -port 5600`, один эмулятор одновременно;
  - чужие AVD (Kiosk_Tab_29, Kiosk_Tab_36, Medium_Phone, Pixel_4, Pixel_9a, e2e_avd) не трогать;
  - пользователь сам может запускать с окном (`--window`).
- **Окружение:** `python3 -I`; `timeout` на macOS нет; свободного места должно быть ≥ 15 ГБ.
- **Процесс** (пожелания пользователя):
  - меньше агентов и повторных проверок;
  - ревью и валидация — в конце вехи;
  - неоднозначности — через Ruling в журнале, без вопросов в ночных прогонах;
  - отчёты — сырьё для текста курсовой: обновлять этот файл и `docs/reports/1-coursework/` после каждой задачи.

### Фраза для старта новой сессии
> Работаем над этапом «курсовая». Прочитай `docs/handoff.md` (раздел «Старт этапа К»), `CLAUDE.md`, `docs/architecture.md` (разд. 1–10, 12) и `docs/stages/1-coursework.md`. Сначала спроси меня про незакоммиченные файлы, затем создай ветку `stage/1-coursework` от `main`, напиши план `docs/superpowers/plans/<дата>-coursework.md` с учётом того, что уже сделано в MVP-A, и согласуй его со мной.

## Журнал

| Дата | Задача | Коммит | Итог |
|---|---|---|---|
| 2026-11-06 | План MVP-A согласован | — | решения — `docs/reports/0-mvp/decisions.md` |
| 2026-11-06 | 0.1 git, wrapper 9.8.2, version catalog, root build | см. `git log` | `./gradlew help` зелёный, все плагины резолвятся |
| 2026-11-06 | 0.2 shared:kernel (Outcome, DomainError, Clock, IdGenerator) | см. `git log` | 12 тестов, покрытие 100 %; нужен `local.properties` с `sdk.dir` (AGP сам ставит платформу 37) |
| 2026-11-06 | 0.3 shared:protocol — DeviceId, Topics, RfJson | см. `git log` | 6 тестов; небезопасные deviceId (/ + # пробел, >64, не ASCII) отклоняются |
| 2026-11-06 | 0.4 shared:protocol — черновик DTO, 15 golden-фикстур, round-trip | см. `git log` | 23 теста протокола; покрытие ≥ 90 %; добавлены фикстуры agent_lifecycle и package_changed |
| 2026-11-06 | 0.5 detekt 2 и Konsist (:konsist-tests) | см. `git log` | detekt чистый (порог длины строки не поднимался); 4 правила Konsist ловят нарушения (проверено мутацией) |
| 2026-11-06 | 0.6 Kover-агрегатор (вариант ci) и GitHub Actions | см. `git log` | `./gradlew build detekt koverVerifyCi` зелёный (1 мин); строки 199/199; гейт проверен нарушением |
| 2026-11-06 | 0.7 стенд — CA (make-ca.sh) и Mosquitto 2.1.2 (TLS 8883 + DynSec + persistence) | см. `git log` | `deploy/test-stand.sh` и `deploy/certs/test-make-ca.sh` зелёные; мутации (anon разрешён) ловятся |
| 2026-11-06 | 0.8 закрытие M0 — отчёт `docs/reports/0-mvp/M0.md` | см. `git log` | M0 закрыт: 39 тестов, покрытие строк 100 %, стенд зелёный |
| 2026-11-06 | Итоговое ревью M0: 6 Important исправлены (решения 22–25), 10 Minor отложены | см. `git log` | 42 теста, стенд зелёный; отложенные Minor — в docs/reports/0-mvp/M0.md |
| 2026-11-06 | 1.1 console:core:mvi: MviStore, Reducer, BaseMviViewModel (10 тестов) | см. `git log` | jvmTest 10/10 зелёные, покрытие модуля 100%, полная сборка exit 0 |
| 2026-11-06 | 1.2 agent:domain: модель считываний (Reading, BatteryState и др.) и порты TelemetrySource/SequenceSource | см. `git log` | jvmTest 11 тестов зелёные, покрытие модуля 100%, полная сборка exit 0 |
| 2026-11-06 | 1.3 CollectTelemetry: изоляция сбоев считываний, Failed(message), CancellationException пробрасывается | см. `git log` | agent:domain jvmTest зелёные, покрытие инструкций 96.7%, строк 94% |
| 2026-11-06 | 1.3 fix: CollectTelemetry ловит Exception, Error пробрасывается | см. `git log` | agent:domain тесты зелёные, покрытие >=90% |
| 2026-11-06 | 1.4 Каталог проверок (43 CheckId), RunCapabilityChecks, ExportCapabilityReport | см. `git log` | agent:domain: 16 тестов в задаче, line coverage модуля 97.5%, build/detekt/kover/konsist exit 0 |
| 2026-11-06 | 1.5 agent:data/platform: чистые функции маппинга (7 файлов) | см. `git log` | тесты agent:data зелёные, ветви platform 50/50 (100%), полная сборка exit 0 |
| 2026-11-06 | 1.5 fix round 1: check зависит от koverVerifyPlatform, тест округления | см. `git log` | гейт platform проверен мутацией (98% -> FAIL), полная сборка exit 0 |
| 2026-11-06 | 1.6 agent:data/collectors: R1–R9, R11, R12, R14 + ReadingCheck/SubscriptionCheck + ChecksModule | см. `git log` | тесты agent:data зелёные (~85), строки модуля 96,7 %, ветви platform 100 %, полная сборка exit 0 |
| 2026-11-06 | 1.7 проверки доступности P1–P3: HTTPS-пробы (классы ошибок, фазы), проба шлюза, Lab-проверки | см. `git log` | agent:data строки 96,1 %, ветви platform 100 %, agent:domain строки 97,2 %, полная сборка exit 0 |
| 2026-11-06 | 1.7 fix round 1: классификатор по errno, P1 отдельной проверкой, tcpReachable, TLS-only клиент | см. `git log` | agent:data строки 96,4 %, agent:domain 97,2 %, ветви platform 100 %, полная сборка exit 0 |
| 2026-11-06 | 1.8 agent:app — FGS specialUse, автозапуск, сторож, HeartbeatLog, L1–L4 | см. `git log` | agent:data строки 97,1 %, agent:app 98,2 %, корень 98,2 %, ветви platform 100 %, полная сборка exit 0; ручная проверка на rf-api36 пройдена |
| 2026-11-06 | 1.8 fix round 1: диспетчер цикла, best-effort журнал, Koin-фабрика сторожа, L3/boot-pin и minor | см. `git log` | agent:data строки 97,2 %, agent:app 98,3 %, агрегат 98,2 %, ветви platform 100 %, полная сборка exit 0 |
| 2026-11-06 | 1.9 Capability Lab (MVI, JSON-экспорт, P1 параллельно) | см. `git log` | agent:presentation строки 98,6 %, agent:data 97,2 %, агрегат 96,3 %, ветви platform 100 %, полная сборка exit 0; ручная проверка на rf-api36: 43 записи в JSON |
| 2026-11-07 | M1: исправления по итоговому ревью вехи (I1–I7) | см. `git log` | тесты: build detekt koverVerifyCi konsist rc=0; domain 99.5%, data 97.5%, aggregate 96.3%; rf-api36: wake lock держится |
| 2026-11-07 | 1.10 закрытие M1 (отчёт M1.md, handoff) | см. `git log` | M1 закрыт: 495 тестов в проекте (453 в M1), строки 97,0 %; Lab на rf-api36: 43 записи, ok 12 / limited 3 / unavailable 3 / not_checked 25 |
| 2026-11-07 | 2.1 домен — Capabilities, команды, ExecuteCommand | см. `git log` | 27 новых тестов (11 Capabilities, 16 ExecuteCommand), agent:domain 76 тестов, строки domain 97,2 %, проект 96,9 %, полная сборка rc=0 |
| 2026-11-07 | 2.2 тестовое приложение и раздача APK | см. `git log` | dummy-waiter 4.13/4.14, apk-host nginx 1.30.6 на 8443; build detekt koverVerifyCi konsist rc=0; test-stand.sh зелёный |
| 2026-11-07 | 2.3 deviceadmin — D1–D6, R10, R13 | см. `git log` | DpmDeviceAdmin (reboot, установка APK с SHA-256 через PackageInstaller, lock task, самовыдача разрешений), R10/R13 (серийный номер маскируется), AdminReceiver, LockTaskActivity; тесты зелёные, data 97,4 %, проект 97,1 %; решения 99–105; ручная проверка DO — 2.5 |
| 2026-11-08 | 2.4 команды обычного режима C1–C4 | см. `git log` | 31 новый тест command (+2 Koin), agent:data строки 97,6 %, агрегат 97,4 %, ветви platform 100 %, полная сборка rc=0; решения 111–113: DIRECT_DO для фонового запуска в документации не подтверждён — проверить в M4 |
| 2026-11-08 | 2.4 раунд 1: исправления ревью (I1–I3, m1–m9) | см. `git log` | тесты command 48 (+17), мутанты I2/I3 убиты; решение 114 |
| 2026-11-08 | 2.5 экран Device Owner и команды в Lab | см. `git log` | тесты зелёные, 3 прогона presentation/app rc=0; покрытие строк: presentation 98,1, data 97,8, domain 98,5, app 98,1, проект 97,4; ручная проверка DO на rf-api36-do: D1-D3, D2 reboot, R10, R13 ок; D4-D6, C2-C4 с оговорками (решения 115-117) |
| 2026-11-08 | 2.5 раунд 1: исправления ревью (I1, I2, m1–m10) | см. `git log` | тесты зелёные, rerun presentation/app rc=0; покрытие строк: presentation 98,3, data 97,8, domain 98,5, app 98,1, проект 97,4; I2 проверен на rf-api36 и rf-api36-do (решения 118-119) |
| 2026-11-08 | 3.1 DynSec: роль device с %u-ACL, operator-dev, 15 dev-клиентов | см. `git log` | test-dynsec-dev.sh 16 проверок PASS (RED -> GREEN), test-stand.sh зелёный, build detekt koverVerifyCi konsist rc=0; M2 ✅; решения 120-122 |
| 2026-11-09 | 3.2 домен MQTT: порты MessagePublisher/BrokerSession/Outbox/ProcessedCommands/ShadowStore, модели, мапперы domain↔протокол по golden-фикстурам | см. `git log` | мапперы 40 тестов (+9 domain), agent:data 518 тестов, строки: data 97,8 %, domain 98,5 %, проект 97,4 %, полная сборка rc=0; решения 123-127 |
| 2026-11-09 | 3.3 хранилище: Room Outbox (10 000, FIFO по приоритету) и журнал ProcessedCommands (200), storageModule | см. `git log` | agent:data 538 тестов, строки проекта 98,1 %, 3 прогона --rerun rc=0, полная сборка rc=0; решения 128-130 |
| 2026-11-09 | 3.4 домен сессии: PublishOrBuffer, FlushOutbox, HandleIncomingCommand (at-most-once, таймауты), ApplyDesiredShadow, порт PayloadEncoder | см. `git log` | agent:domain 158 тестов (54 новых), строки domain 95,5 %, проект 96,3 %, полная сборка rc=0; мутанты: mark после execute, удаление пачкой, без Mutex убиты; решения 131-135 |
| 2026-11-09 | 3.5 учётка устройства: Keystore (L5), CredentialStore, debug-ресивер DevConfigReceiver (DUMP) | см. `git log` | agent:domain +ConfigureBrokerCredentials, 3 прогона --rerun app/data rc=0, полная сборка rc=0; строки проекта 96,1 %; L5 на rf-api36 ok до и после reboot; решения 136-139 |
| 2026-11-09 | 2.6 закрытие M2: отчёт M2.md, метрики, handoff; исправления по ревью вехи (C1, I1–I3, m1–m9, решения 140–147) | см. `git log` | 1070 тестов, строки проекта 96,2 %; rerun app/data rc=0, полная сборка rc=0; D3/киоск/reboot проверены на rf-api36-do |
| 2026-11-09 | 3.6a MQTT-сессия: `MqttBrokerSession` над `HiveMqLink`, TLS-пиннинг CA стенда (debug), LWT с `connId`, автопереподключение 1–120 с, команды/`desired` с ack после обработки, досылка outbox, телеметрия и события в MQTT, `FileShadowStore`, M1 в Lab | см. `git log` | agent:data 704 теста, всего ~1195; строки проекта 93,3 %, data 90,9 % (HiveMqLink без тестов), domain 96,1 %; полная сборка rc=0; M1 на `rf-api36`: `online`, телеметрия 30 с, LWT с тем же `connId`; решения 148–157 |
| 2026-11-09 | 3.6b `capability_check` из Lab, debug-кнопки M2/M7 (`debug_seq`), `desired` в циклы (интервал, `watchedApps`, `ProbeLoop`) | см. `git log` | решения 158–162; ручной проверки нет (п. 29), M2/M7/P4 — в 3.7; кнопки: «Публикация в чужой топик», «Сгенерировать N событий» |
| 2026-11-10 | Раунд исправлений по ревью M3 (I1–I5, M6, M7, M11, M17) | см. `git log` | решения 170–178; 1286 тестов (data 765, domain 215), строки: data 91,7 %, domain 96,5 %, проект 93,9 %; полная сборка rc=0; `test-dynsec-dev.sh` проверен только `bash -n`, живой прогон 16/16 — за контроллером |
| 2026-11-10 | 3.9, M4: закрытие M3, прогон эмуляторов 26/36 (37 не стартует), ТЗ v0.3 | см. `git log` | MVP-A закрыт: ⚠️ RS1/RS2 (debug, цели сохраняются), ⚠️ S1 на 1 000; MVP-B — остальное |
| 2026-11-11 | AGP 9.5.1 → 9.3.1 (совместимость с Android Studio) | см. `git log` | решение 187; подавление lint в `SerialCollector` перенесено на функцию; полная сборка rc=0 |
| 2026-11-11 | `run-matrix.sh`: `--window`, MQTT-лог прогона (`logs/run-matrix/`), `--do` (D3 установка и обновление, D5, D2 командами по MQTT), отказ при занятом AVD | не закоммичено | прогоны `rf-api36` и `rf-api36-do` rc=0; в DO-логе пришли `package_changed` (R12), события задерживались до 60 с при непустом outbox |
| 2026-11-11 | HTML-отчёты MVP-A (обзор, 22 сценария); `deploy/README.md`: `O()` вместо `$O` для zsh; `0-mvp.md`: RS → ⚠️ | не закоммичено | `swarm-report/mvp-a-*-2026-11-11.html` |
| 2026-11-11 | Handoff к курсовой: раздел «Старт этапа К» | не закоммичено | следующий шаг — план `docs/superpowers/plans/<дата>-coursework.md` |
| 2026-11-11 | Старт К: ветка `stage/1-coursework`, план `2026-11-11-coursework.md`, Rulings 200–217 | см. `git log` | базовый гейт на ветке rc=0 |
| 2026-11-11 | КМ1: протокол (аудит 14 расхождений, `threshold`/`fg_*`, `expectedStatus`, REST DTO, фикстуры на всё), `shared:shadow`, `shared:probes`, перенос правил из агента, Rulings 218–228 | `5802f1b`, `4c11216`, `a0a5dea` + docs | 1340 тестов, строки проекта 94,1 %, `shared:shadow`/`probes` 100 %; гейт rc=0 перед каждым кодовым коммитом; отчёт `K1.md` |
| 2026-11-11 | КМ2a: 2.2 `server:data` (репозитории, миграции, ingest, публикации, DynSec, безопасность) + тесты; учётка DynSec `backend`; Rulings 229–243 (229–240 восстановлены по коду) | `f23e836`, `6027554`, `bfeb62a` + docs | 110 тестов `server:data` (Testcontainers PostgreSQL и Mosquitto/DynSec, сценарии К3), строки 98,5 %; проект 95,6 %; исправлены: успешная публикация считалась таймаутом, потеря сообщения на границе окна пачки, серверные модули вне Kover-гейта; `test-dynsec-dev.sh` на стенде 21/21 |
| 2026-11-11 | КМ2b: 2.3 `server:api`, 2.4 `server:app` и стенд (compose: postgres, migrate, backend, seed, toxiproxy; nginx → API; `prepare-stand.sh`, `test-backend.sh`); исправлено переподключение бэкенда к брокеру (дефект КМ2a); Rulings 244–262 | `13c9c8b`, `038e59e`, `b5cc6a1`, `9322a58` + docs | КМ2 закрыт: гейт rc=0 перед каждым коммитом, `docker compose --profile dev up -d --wait` + `test-backend.sh` 18/18 (RED 502 → GREEN), утечек секретов 0; 1 618 тестов, `server:api` 98,8 %, `server:app` 93,9 %, проект 95,9 %; контракт для КМ3/КМ4 — `K2.md` |
| 2026-11-11 | КМ3: агент обычного режима — `RunProbes`/`probe_state`, `EvaluateThresholds`, `FlushTrigger`, дедупликация `package_changed`, допуск часов, `run_probe`/`collect_diagnostics`, `expectedStatus`, `Provision` + `DEV_PROVISION`, мастер и экран статуса, `status.role`, Lab только в debug; Rulings 263–278 | `709101e` + docs | КМ3 закрыт: гейт rc=0 перед кодовым коммитом, `verifyReleaseNoDebugSurface` зелёный; 1 768 тестов, domain агента 98,7 %, presentation 95,2 %, проект 96,0 %; на эмуляторе не запускалось (КМ5) — `K3.md` |
| 2026-11-12 | КМ4: `server:simulator` (профили, поведение агента, MQTT/REST-polling, YAML, CSV, измеритель), образ и сервис `simulator`, сеть `control`, оркестратор и `analyze.py`; регистрация 5 000; 16 прогонов эксперимента; Rulings 279–291 | `ccebdbe` + docs | КМ4 закрыт: гейт rc=0 перед кодовым коммитом; все прогоны rc=0 (240/240 команд, пропажа 10/10); N = 1 000: трафик MQTT 2,64 МБ/сутки против 4,60–12,99 у REST, p50 11,2 мс против 2,29–16,88 с; N = 5 000 выполнено; стенд — умолчания, `test-backend.sh` 18/18; 1 840 тестов, проект 96,3 % |
| 2026-11-12 | КМ5 5.2: валидация S1, S2′, S4, S5, S7′ и сокращённого ночного прогона К2 на стенде и `rf-api36`; скриншоты мастера и статуса; Rulings 294–300 | см. `git log` (docs) | S1/S4/S5/S7′/S2′ ✅, ночной прогон сокращён ✅ (реш. 295); V-1 Critical (ingest после рестарта брокера), V-2 Important (`delta` проб), V-3…V-5 Minor — `validation.md`; `swagger-ui` не снят (реш. 297); стенд поднят, Toxiproxy без токсиков, эмулятор выключен |
| 2026-11-12 | КМ5 5.3: раунд исправлений — V-1, V-2, R-1…R-8, R-10, R-20 (код, TDD), R-9, V-3 (документация); Minor — «Отложено в этап П»; Rulings 301–313 | `118ea87`, `dd9e211`, `49c8c29` + docs | гейт rc=0 (третий прогон: detekt и копия OpenAPI исправлены); 1 869 тестов, проект 96,3 %; стенд: `test-backend.sh` 20/20 (приём после рестарта брокера, `delta` пробы без `reference`), `test-dynsec-dev.sh` 22/22; эксперимент не перепрогонялся (R-4, R-5 — следующий исполнитель); стенд поднят, умолчания, Toxiproxy без токсиков |
| 2026-11-12 | КМ4, серия 2: перепрогон 16 прогонов эксперимента после ревью КМ5 (окно 600 с, вход измерителя до окна), `analyze.py` (пик CPU, архив серии 1, keep-alive по журналу брокера, поздние команды), `results.md`, графики, K4.md «Серия 2»; Rulings 314–317 | см. `git log` | 16/16 rc=0; CPU REST в 5–17 раз выше MQTT при N ≥ 1 000 (bcrypt раз в TTL), трафик и задержки — как в серии 1 (REST +10…13 % из-за `X-RateLimit-*`); гейт rc=0; стенд по умолчанию, `test-backend.sh` 20/20 |
| 2026-11-12 | КМ6: записка (глава 4 по серии 2, заключение, приложения А–Г, 77 → 53 стр.), генератор docx, закрытие этапа К (отчёт этапа, ТЗ v0.4, этап `[x]`, «Передаётся в практику»); Rulings 318–321 | `34711a9` + docs | `build_docx.py --strict` 0 ошибок / 0 `[[TODO]]`; Word: промежуточные проходы ок, финальный завис — вёрстка и PDF за пользователем; утечек секретов 0; этап К закрыт в ветке, merge и тег — пользователь, далее — П |
| 2026-11-22 | Доработка записки без Word: титул из `title.local.yaml` (+ `title.example.yaml`, `.gitignore`), `cantSplit`/`tblHeader`/`updateFields`, параметры генератора для П; объём и приёмка К + FR-AG-53, 71, 72, 79, 80, FR-BR-08, FR-BE-14 (тесты по ссылкам), фраза в 3.7.1; Rulings 322–326 | см. `git log` | `build_docx.py --strict` 0 ошибок / 0 предупреждений / 0 `[[TODO]]`; проверено python-docx: 23/23 шапки, 196/196 строк `cantSplit`, `updateFields=true`, титул — заглушки; Word не запускался; без теста: таймаут публикации 10 с, retained/QoS 1 через рестарт брокера |
| 2026-11-22 | П, ПМ1 (поток A): контракт консоли — DTO в `shared:protocol` `rest.console`, WS `rest.console.ws`, `openapi.yaml` с `x-planned`, 38 фикстур, `ConsoleContractTest`, Konsist «нет своих DTO в `server:api`»; версии консоли в toml (резолв и компиляция — спайком), `console/modules.settings.gradle.kts`, блок `// console` в Kover; Rulings 430–442 | см. `git log` | гейт rc=0, 1 897 тестов, строки 96,46 %; worktree B — от этого коммита |
| 2026-11-22 | П, ПМ2 (поток A): тревоги R-01…R-06 (факты-условия, `RuleEngine` 37 строк таблицы, транзакция приёма), `V2__alerts.sql`, шина, API тревог, сводки, истории команд и поиска устройств; Rulings 443–449 | см. `git log` | гейт rc=0, 1 946 тестов, строки 96,7 % |
| 2026-11-22 | П, ПМ3 (поток A): инциденты (классификатор 19 строк таблицы, сверка, подавление, тик), сессии с семейством и потолком, logout, WebSocket с хабом, nginx WS, `test-backend.sh`; Rulings 450–457 | `fdb40e7` + см. `git log` | гейт rc=0, 1 983 теста, строки 96,85 % |
| 2026-11-23 | П, ПМ4 (поток A): отказы устройств, `synthetic`, генератор эпизодов, эталон CSV, `prepare` (S8-01…12, 72 устройства), сценарии и `accuracy.py`; стенд пересобран, `test-backend.sh` 24/24, smoke `s8-a` 12/12; окно прогона в оценке; Rulings 458–462 | `fa8e70e`, `3535bca` | гейт rc=0, домен симулятора 99,1 % |
| 2026-11-23 | П, ПМ5 (поток A): `desired` по ролям из конфига, `rf.watchedApps`, `<queries>`; бэклог К V-4, V-5, R-11…R-15, R-17, R-1/R-2, R-7, V-1; FR-AG-79, FR-BR-08 (находка: очередь QoS 1 офлайн-устройства теряется при рестарте брокера); Rulings 463–469 | `c7ce3fb`, `62238d0`, `1526660`, `6603658`, `894eb2f` | гейт rc=0, 2 041 тест, строки 96,85 % |
| 2026-11-23 | П, ПМ6–ПМ8 (поток B) слиты в `stage/2-practice`: консоль — 51 модуль, 10 фич FR-CN-01…10, `ConsoleArchitectureTest`; Rulings 470–491 | `10d2f68` | 264 теста консоли, покрытие консоли 96,46 % |
| 2026-11-23 | П, ПМ11 валидация на стенде и `rf-api36`: S1–S8, вход и сессии, WS через nginx (4401), точность 40 мин; дефекты V-1…V-10; Rulings 510–513 | `806742f` | S8 а/б/в ✅; S1–S7 ✅ на стенде, в консоли с обходами (V-1 падение обзора, V-2 WS консоли, V-3 вкладки, V-4 тень); точность 86,5 % (V-5, V-6; пересчёт 93,8 % / 100 %) |
| 2026-11-23 | П, ПМ13: отчёт по практике — гл. 3 сверена, гл. 4, заключение, приложение Б, рис. 4.1–4.3 из снимков ПМ11; отчёт этапа, ТЗ v0.5, `2-practice.md`, swarm-report; маркеры `ПМ12-перепроверка`; Rulings 550–558 | коммит ПМ13 | `build_report.py --strict` 0 ошибок; `--final` — 91 (заглушки + маркеры); Kotlin не менялся, гейт не нужен; ПМ12 идёт в ветке fix |
| 2026-11-23 | П, ПМ12 слит (`5bcd6cd`), перепроверка (`bf4e7e8`, V-11 `9a063d0`); ПМ13 закрытие: маркеры `ПМ12-перепроверка` сняты, гл. 3–4, заключение и приложение Б по второму прогону, рис. 4.1–4.3 из переснятых снимков, отчёт этапа, ТЗ v0.5 (окно повтора refresh), `2-practice.md` — приёмка `[x]`, план ПМ10–ПМ11 `[x]`; Rulings 563 | коммит закрытия П | этап П закрыт в ветке: точность 96/96, 2 333 теста, покрытие 96,81 %; `--final` — 79 заглушек предприятия; merge в `main` и тег `practice` — пользователь; далее — Д |
| 2026-11-23 | Старт Д: план `2026-11-23-diploma.md` (потоки A–D, вехи ДМ1–ДМ19, критический путь ≈ 68 ч), Rulings 600–629 (решения пользователя 600–608), каркас отчёта этапа `docs/reports/3-diploma/README.md` | см. `git log` | гейт не нужен (только docs); следующий шаг — ДМ1 (A) и ДМ14 (D) |
| 2026-12-05 | Д, ДМ1 (поток A): контракт Д в `shared:protocol`/`shared:shadow`, 33 фикстуры + `restaurant-validation-cases.json`, `openapi.yaml` 2.0.0-diploma (21 `x-planned`), версии BouncyCastle/ZXing/CameraX, Konsist; спайк mTLS — вариант 2 «сертификат + пароль DynSec»; Rulings 630–641 | коммит ДМ1 | гейт rc=0, 2 367 тестов, покрытие 96,77 % |
| 2026-12-05 | Д, ДМ2 (поток A): роли и права, область наблюдателя, аудит, подтверждение опасных и групповые команды, V5; Rulings 642–649 | `a0cbed8`, `45edb9d`, `6ddb065` | гейт rc=0, 2 400 тестов, покрытие 96,69 % |
| 2026-12-05 | Д, ДМ3 (поток A): DynSec-роли ресторанов, CA устройств, mTLS 8884, сертификаты, `dynsec-sync`, `test-security.sh`; Rulings 650–652 | `be419ac` | гейт rc=0 |
| 2026-12-05 | Д, ДМ4 (поток A): рестораны (часы), профили, правила, R-10…R-12, изменения контракта для B; Rulings 653–656 | `59ab0d5`, `dad706c`, `10d7f29`, `48075b4` | гейт rc=0, 2 439 тестов, покрытие 96,51 % |
| 2026-12-05 | Д, ДМ5 (поток A): TimescaleDB (V9 гипертаблицы, V10 `probe_1h`/`telemetry_1h`), доступность, отчёты и CSV, `x-planned` сняты; Ruling 657. Поток A завершён | `4e302de` | гейт rc=0, 2 476 тестов, покрытие 96,54 % |
| 2026-12-05 | Д, ДМ6–ДМ18 и закрытие ДМ19b.5. B (ДМ6–ДМ9) и C (ДМ10–ДМ13) слиты. Ревью: Critical 0, Important 20, Minor 58. Валидация на VPS-подобном профиле: S1–S9, 10 000, RS1/RS2; V-1…V-7. Исправления: KD-1…KD-5, RV-1…RV-20, V-2…V-7, миграции V11–V13. Закрытие: отчёт этапа, ТЗ v0.6, `3-diploma.md`, swarm-report. Записка — в ветке D, слияние за оркестратором. Rulings 760–803 | `eda3251`, `ee57310`, `5511be2`, `1aef980`, `aa53d1a` … `006172d`, `237b61e` + коммит закрытия | гейт rc=0 на `006172d`, 2 886 тестов, покрытие 96,12 %; этап закрыт в ветке, кроме финала записки |
