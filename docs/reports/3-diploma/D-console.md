# Поток B — Desktop-консоль (этап Д)

Исполнитель — поток B (реш. 609), worktree `../RestoFleet-wt-console`, ветка `stage/3-diploma-console` (от ДМ1, `6f1d4e9`). План — `docs/superpowers/plans/2026-11-23-diploma.md`, вехи ДМ6–ДМ9. Решения потока — `decisions.md`, раздел «Поток B» (670–699).

## Прогресс

Раздел ведётся по ходу работы, чтобы после обрыва API можно было продолжить с последнего пункта.

- 05.12 — ДМ8 готова: доступность (`Heatmap` в `core:ui`, плитки, панель ячейки), профили (слои, форма с «наследуется / задано здесь», JSON, проверка итога, 409, «применено X из Y»); гейт rc=0 с первой попытки после правок detekt.
- 05.12 — ДМ7 готова: рестораны (карточка, создание, правка, часы, фикстура валидации), QR + `EXTRA_IS_SENSITIVE`, подтверждение опасных (428), групповые команды; гейт №1 rc=1 (detekt, `NullNavigator`), №2 rc=0.
- 05.12 — гейт ДМ6 №1 rc=1 (5 замечаний detekt: ReturnCount, MatchingDeclarationName, MaxLineLength), №2 rc=0.
- 05.12 — ДМ6 начата: спайк `childPanels` (реш. 670), `PermissionGate`/`UserPermissions`/`Rights`, `GET /me` (`SyncCurrentUser`), `DesktopMainComponent` + `SectionComponent`, `app-desktop` (окно 1440×900, `--snapshot-tour`), права в UI (`LocalPermissions`), починка `AlertsRepositoryTest` (реш. 674).

**Последний зелёный коммит:** ДМ9 (`feat(console): rules editor, reports with CSV, audit, desktop finale`, гейт rc=0). **Текущий шаг:** ДМ6–ДМ9 закрыты. **Осталось:** слияние оркестратором (ДМ15), валидация (ДМ17). **Известные проблемы:** —

## Изменения контракта (заявки к A)

- `RestaurantDto`/`GET /restaurants`: счётчики устройств `devicesOnline`/`devicesTotal` (сейчас консоль считает их по `GET /devices`, до 1000 устройств; больше — счётчики скрыты). Не блокирует (реш. 676).
- `UpdateRestaurantRequestDto.workHours`: способ вернуть «часы не заданы» после того, как они были заданы (сейчас консоль шлёт неделю 00:00–24:00; реш. 677).

## После слияния ДМ1–ДМ5 (реш. 685)

Консоль подстроена под контракт A (`dad706c`): `ShadowChanged`, счётчики ресторанов, `clearWorkHours`, корзина недели 1 ч; DTO отчётов и доступности сверены с `openapi.yaml`. Запуск: `./gradlew :console:app-desktop:run -Prf.server=https://<стенд> -Prf.standCa=<ca.pem>` (`-Prf.devTools=true` + `RF_CONSOLE_*` для обхода). Заявки к A закрыты.

## Отклонения

- —

## Итоги ДМ6–ДМ9

**Метрики.** Гейт каждой вехи rc=0 (повторы из-за detekt: ДМ6 №2, ДМ7 №2, ДМ9 №3). Тестов консоли и Konsist — 525 в отчётах Gradle, 0 упавших (у каждой фичи — domain, data, ui). Пороги Kover модулей (domain ≥ 90, ui ≥ 85, data ≥ 80, проект ≥ 80) выполнены — иначе гейт не был бы зелёным.

**Что сделано.** ДМ6 — `DesktopMainComponent` (10 секций, «список + карточка», одна панель при ширине < 1100 dp), права `GET /me` (`PermissionGate`, `LocalPermissions`), `app-desktop` (окно 1440×900, `--snapshot-tour`). ДМ7 — рестораны (создание, правка, часы, общая фикстура валидации), QR и безопасное копирование, подтверждение опасных команд (428/412), групповые команды. ДМ8 — доступность (тепловая карта), профили (слои, JSON, проверка итога, 409, «применено X из Y»). ДМ9 — правила, отчёты с CSV, аудит, ручное обновление списков, `shadow_changed`, починка `AlertsRepositoryTest`.

**Запуск Desktop против стенда.** Свойства JVM: `-Drf.server=https://<стенд> -Drf.standCa=<ca.pem>`; обычный запуск — `./gradlew :console:app-desktop:run`. Обход без окна: `-Drf.devTools=true`, переменные `RF_CONSOLE_LOGIN` и `RF_CONSOLE_PASSWORD_FILE` (файл с паролем), аргумент `--snapshot-tour <каталог>`; снимки тестов на `MockEngine` — `RF_TOUR_KEEP=<каталог> ./gradlew :console:app-desktop:test`.

## Отклонения

- Карточка в `--snapshot-tour` — по эвристике нажатий, на пустых списках её нет (реш. 684).
- Ручных запусков Desktop и эмулятора внутри вех не было (указание этапа); визуально проверены только PNG теста обхода на `MockEngine`.
