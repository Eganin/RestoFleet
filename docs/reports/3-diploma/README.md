# Этап Д (диплом) — отчёт этапа

Ветка `stage/3-diploma` (от `main` после слияния П, тег `practice`), старт 23.11.2026, ночной прогон без пользователя (реш. 600–608). План — `docs/superpowers/plans/2026-11-23-diploma.md`, спецификация — `docs/stages/3-diploma.md`, решения — `decisions.md` (старт 600–629, поток A 630–669, B 670–699, C 700–729, D 730–749, финал 750+). **Статус: план утверждён, вехи не начаты.** Слияние в `main` и тег `diploma` — пользователь.

> Каркас. Заполняет оркестратор в ДМ19b по отчётам потоков: `D-backend.md` (A), `D-console.md` (B), `D-agent.md` (C), `D-thesis.md` (D), `review.md` (ДМ16), `validation.md` (ДМ17), `D-fixes.md` (ДМ18).

## Итоги по вехам

| Веха | Что сделано | Коммиты | Отчёт |
|---|---|---|---|
| Старт | План Д, Rulings 600–629 | — | `decisions.md` |
| ДМ1 Контракт, спайк mTLS (A) | | | `D-backend.md` |
| ДМ2 Роли, доступ, аудит, опасные и групповые команды (A) | | | `D-backend.md` |
| ДМ3 DynSec-роли ресторанов, mTLS, CA устройств (A) | | | `D-backend.md` |
| ДМ4 Рестораны, профили, правила, R-10…R-12 (A) | | | `D-backend.md` |
| ДМ5 TimescaleDB, доступность, отчёты (A) | | | `D-backend.md` |
| ДМ6 Desktop: каркас, панели, роли в UI (B) | | | `D-console.md` |
| ДМ7 Рестораны, QR, подтверждение и групповые команды (B) | | | `D-console.md` |
| ДМ8 Доступность, профили (B) | | | `D-console.md` |
| ДМ9 Правила, отчёты, аудит (B) | | | `D-console.md` |
| ДМ10 Агент: DO, тень AG-52, групповые команды (C) | | | `D-agent.md` |
| ДМ11 Агент: QR, mTLS, CA флота (C) | | | `D-agent.md` |
| ДМ12 Агент: телеметрия, события, буфер, мастер (C) | | | `D-agent.md` |
| ДМ13 Симулятор 10 000, VPS-профиль (C) | | | `D-agent.md` |
| ДМ14 Записка: каркас, гл. 1, 2, 5, генераторы (D) | | | `D-thesis.md` |
| ДМ15 Слияние | | | — |
| ДМ16 Ревью | | | `review.md` |
| ДМ17 Валидация | | | `validation.md` |
| ДМ18 Исправления | | | `D-fixes.md` |
| ДМ19 Записка, артефакты, закрытие | | | этот файл |

## Метрики

- **Гейт** `./gradlew build detekt koverVerifyCi :konsist-tests:test --continue`: —
- **Тесты:** — (на старте этапа — 2 333)
- **Покрытие строк** (Kover, `ci`): — (на старте — 96,81 %)
- **Табличные тесты:** `ShadowMergeTest`, `WorkScheduleTest`, `AccessPolicyTest`, `EndpointAccessMatrixTest`, `RestaurantRulesTest`, `RuleSettingsResolverTest`, `RuleDurationTest`, `CsvWriterTest`, `DeviceOwnerCommandsTest`, `KioskPolicyTest`, `PermissionGateTest` — строк: —
- **Стенд:** `test-backend.sh` —, `test-security.sh` —, миграции V1–V—

## Приёмка (`docs/stages/3-diploma.md`, разд. 7)

| Критерий | Результат |
|---|---|
| S1–S9; S9: `reboot` в обычном режиме → `unsupported: requires_device_owner`, в DO → перезагрузка, киоск с браузером | — |
| Рестораны создаются и правятся в Desktop-консоли, изменения видны в аудите | — |
| 10 000 устройств на 4 vCPU / 8 ГБ | — |
| Агент: ОЗУ ≤ 60 МБ, трафик ≤ 20 МБ/сутки | — |
| Система работает на VPS | — (VPS-подобный профиль локально, реш. 601) |
| Экономическое обоснование, записка ВКР, руководство пользователя, акт о тестировании | — |

## Пояснительная записка и артефакты

`docs/diploma/*.md` → `docs/diploma/RestoFleet-thesis.docx` (в `.gitignore`), презентация `RestoFleet-defense.pptx`, доклад `speech.md`: —

## Отклонения

- VPS не арендован — VPS-подобный профиль локально (реш. 601).
- Device Owner — только эмулятор `rf-api36-do`, планшет до защиты (реш. 603).
- Нагрузка 10 000 — сокращённый прогон с экстраполяцией (реш. 604).
- —

## Что не проверено

- —

## Направления развития

- —
