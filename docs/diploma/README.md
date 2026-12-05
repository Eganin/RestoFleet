# Пояснительная записка ВКР — исходники

Структура — по образцу кафедры информационных технологий НТИ (филиал) УрФУ и ГОСТ 7.32-2017 (реш. 730–734 в `docs/reports/3-diploma/decisions.md`). Тема — `docs/stages/3-diploma.md`. Разметка — как у курсовой (`docs/coursework/README.md`, «Соглашения») и практики (`docs/practice/README.md`): заголовки `#`/`##`/`###` с номерами, подпись «Таблица N.M — …» над таблицей, рисунок `[[FIG: id | Подпись | описание]]`, ссылки на источники `[n]`, заглушки `[[ДАННЫЕ ПРЕДПРИЯТИЯ: …]]` и `[[TODO …]]` (метки этапа `[[TODO ДМ19: …]]` закрыты в ДМ19b).

## Файлы (порядок в документе)

| Файл | Элемент |
|---|---|
| `title.example.yaml` | титул по образцу НТИ УрФУ; свои реквизиты — в `title.local.yaml` (в `.gitignore`) |
| `00-abstract.md` | РЕФЕРАТ (перед содержанием; `{стр}`, `{рис}`, `{табл}`, `{источн}`, `{прил}` подставляет генератор) |
| — | СОДЕРЖАНИЕ (поле TOC, Word обновляет при открытии) |
| `01-abbreviations.md` | ПЕРЕЧЕНЬ СОКРАЩЕНИЙ И ОБОЗНАЧЕНИЙ (строка «сокращение — расшифровка», по алфавиту: кириллица, затем латиница) |
| `02-intro.md` | ВВЕДЕНИЕ |
| `10-requirements.md` | 1 Разработка требований (1.1 анализ предметной области, 1.2 выявление, 1.3 анализ, 1.4 спецификация) |
| `20-design.md` | 2 Проектирование (2.1 эскизное, 2.2 детальное, 2.3 интерфейсное) |
| `30-implementation.md` | 3 Особенности реализации и тестирования (3.1–3.4) |
| `40-organization.md` | 4 Организационно-экономические аспекты (4.3 — таблицы из `tools/diploma/economics.py` между маркерами `econ:begin/end`) |
| `50-security.md` | 5 Информационная безопасность и защита информации |
| `90-conclusion.md` | ЗАКЛЮЧЕНИЕ |
| `99-sources.md` | СПИСОК ИСПОЛЬЗОВАННЫХ ИСТОЧНИКОВ (по порядку первого упоминания) |
| `appendix-a-tz.md` … `appendix-d-user-guide.md` | приложения А (сокращённое ТЗ), Б (протокол испытаний), В (акт о тестировании), Г (руководство пользователя) |
| `slides.md`, `speech.md` | презентация к защите и текст доклада |

Объём основной части (введение — заключение) — 60–80 стр. по оценке генератора (реш. 605).

## Рисунки

Свои схемы — `tools/diploma/figures.py` → `img/<id>.png`. Общие с курсовой и практикой (`it-landscape`, `bpmn-as-is`, `topic-tree`, `incident-pipeline` и др.) берутся из `docs/coursework/img`, `docs/practice/img` без копий. Снимки экранов — копии PNG валидации ДМ17 (`docs/reports/3-diploma/img/`, уменьшены до 1440 px) под id рамок (реш. 746):

| Рисунок | id | Снимок ДМ17 |
|---|---|---|
| 3.3 | `desktop-observer` | `d-observer-04-restaurants-card` |
| 3.4 | `desktop-restaurant-edit` | склейка (PIL): правая панель `d-rest-04-edit-hours` (x 661–1440) + список `d-rest-06-audit` (x 96–660) |
| Г.1 | `guide-login` | `c-01-login` (общий экран входа консоли, пароль скрыт) |
| Г.2 | `guide-overview` | `d-support-01-overview` |
| Г.3 | `guide-incident` | `d-support-02-incidents-card` |
| Г.4 | `guide-availability` | `d-admin-03-availability` |
| Г.5 | `guide-restaurant` | `d-rest-04-edit-hours` |
| Г.6 | `guide-device` | `d-admin-05-devices-card` |
| Г.7 | `guide-provisioning` | `d-prov-01-form` (до выпуска кода) |
| Г.8 | `guide-profiles` | `d-admin-07-profiles-card` |
| Г.9 | `guide-agent-status` | `a-do-01-status` |


## Как собрать

```
/tmp/rf-venv/bin/python -I tools/diploma/figures.py                 # схемы
/tmp/rf-venv/bin/python -I tools/diploma/economics.py               # таблицы 4.3
/tmp/rf-venv/bin/python -I tools/diploma/renumber_sources.py        # порядок источников
/tmp/rf-venv/bin/python -I tools/diploma/build_thesis.py --strict   # RestoFleet-thesis.docx и отчёт
/tmp/rf-venv/bin/python -I tools/diploma/build_slides.py            # RestoFleet-defense.pptx
```

Перед сдачей: `build_thesis.py --strict --final` — ошибок быть не должно (заглушки и TODO — ошибки). Содержание, номера страниц и объём в реферате (поле NUMPAGES) Word обновляет при открытии; «Продолжение таблицы» вписывается при вёрстке. docx, pptx и PDF в git не попадают.

## Что вписывает пользователь

- `title.local.yaml`: ФИО, группа, шифр документа, руководитель, консультанты, нормоконтролёр, год.
- `[[ДАННЫЕ ПРЕДПРИЯТИЯ: …]]` в тексте и в `tools/diploma/economics_inputs.json` (затем `economics.py`).
- `[[TODO проверить: …]]` — значения открытых данных и выходные данные источников на дату сдачи.
- Проверка на заимствования (≤ 25 %) — сервис «Антиплагиат» по памятке кафедры; заключение — по образцу кафедры.
