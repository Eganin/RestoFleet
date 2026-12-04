# Поток B — Desktop-консоль (этап Д)

Исполнитель — поток B (реш. 609), worktree `../RestoFleet-wt-console`, ветка `stage/3-diploma-console` (от ДМ1, `6f1d4e9`). План — `docs/superpowers/plans/2026-11-23-diploma.md`, вехи ДМ6–ДМ9. Решения потока — `decisions.md`, раздел «Поток B» (670–699).

## Прогресс

Раздел ведётся по ходу работы, чтобы после обрыва API можно было продолжить с последнего пункта.

- 05.12 — ДМ8 готова: доступность (`Heatmap` в `core:ui`, плитки, панель ячейки), профили (слои, форма с «наследуется / задано здесь», JSON, проверка итога, 409, «применено X из Y»); гейт rc=0 с первой попытки после правок detekt.
- 05.12 — ДМ7 готова: рестораны (карточка, создание, правка, часы, фикстура валидации), QR + `EXTRA_IS_SENSITIVE`, подтверждение опасных (428), групповые команды; гейт №1 rc=1 (detekt, `NullNavigator`), №2 rc=0.
- 05.12 — гейт ДМ6 №1 rc=1 (5 замечаний detekt: ReturnCount, MatchingDeclarationName, MaxLineLength), №2 rc=0.
- 05.12 — ДМ6 начата: спайк `childPanels` (реш. 670), `PermissionGate`/`UserPermissions`/`Rights`, `GET /me` (`SyncCurrentUser`), `DesktopMainComponent` + `SectionComponent`, `app-desktop` (окно 1440×900, `--snapshot-tour`), права в UI (`LocalPermissions`), починка `AlertsRepositoryTest` (реш. 674).

**Последний зелёный коммит:** ДМ8 (`feat(console): availability heatmap and parameter profiles`, гейт rc=0). **Текущий шаг:** ДМ9 (9.1 правила). **Осталось:** ДМ9. **Известные проблемы:** —

## Изменения контракта (заявки к A)

- `RestaurantDto`/`GET /restaurants`: счётчики устройств `devicesOnline`/`devicesTotal` (сейчас консоль считает их по `GET /devices`, до 1000 устройств; больше — счётчики скрыты). Не блокирует (реш. 676).
- `UpdateRestaurantRequestDto.workHours`: способ вернуть «часы не заданы» после того, как они были заданы (сейчас консоль шлёт неделю 00:00–24:00; реш. 677).

## Отклонения

- —
