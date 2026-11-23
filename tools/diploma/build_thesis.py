"""Сборка пояснительной записки ВКР из docs/diploma/*.md в docx тем же генератором, что курсовая и практика (реш. 605, 627).

Оформление, разбор разметки и проверки (рисунки, таблицы, ссылки, источники, [[TODO]]) — tools/coursework/build_docx.py;
заглушки [[ДАННЫЕ ПРЕДПРИЯТИЯ: …]], запрет ООО «Имя» и режим --final — tools/practice/build_report.py. Оба импортируются
как модули и не меняются. Здесь добавлены:
  - умолчания ВКР: --src docs/diploma, --out docs/diploma/RestoFleet-thesis.docx, вид работы «ВЫПУСКНАЯ
    КВАЛИФИКАЦИОННАЯ РАБОТА», тема по ТЗ 16.5, титул docs/diploma/title.local.yaml (в .gitignore), без него —
    заглушки из образца title.example.yaml;
  - оценка объёма основной части (введение, главы, заключение) в страницах по знакам и рисункам, цель 60–80 стр.:
    в черновике выход за диапазон — предупреждение, с --final — ошибка;
  - --regress: проверка, что курсовая и отчёт по практике по-прежнему проходят свои генераторы (--check --strict).

Запуск (python-docx и PyYAML — из venv вне репозитория, см. tools/coursework/README.md):
  /tmp/rf-venv/bin/python -I tools/diploma/figures.py                  # рисунки docs/diploma/img/*.png
  /tmp/rf-venv/bin/python -I tools/diploma/build_thesis.py --strict    # черновик: docx и отчёт
  /tmp/rf-venv/bin/python -I tools/diploma/build_thesis.py --check     # только отчёт
  /tmp/rf-venv/bin/python -I tools/diploma/build_thesis.py --check --regress   # + курсовая и практика
  /tmp/rf-venv/bin/python -I tools/diploma/build_thesis.py --strict --final    # перед сдачей
"""
import argparse
import importlib.util
import re
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
PRACTICE = ROOT / "tools" / "practice" / "build_report.py"

SRC = ROOT / "docs" / "diploma"
OUT_NAME = "RestoFleet-thesis.docx"
TITLE_LOCAL = SRC / "title.local.yaml"
TITLE_EXAMPLE = SRC / "title.example.yaml"
WORK_TYPE = "ВЫПУСКНАЯ КВАЛИФИКАЦИОННАЯ РАБОТА"
TOPIC = ("Разработка IoT-платформы мониторинга и удалённого управления устройствами ресторанной сети "
         "(на примере ООО „…“)")

VOLUME_MIN, VOLUME_MAX = 60, 80     # страниц основной части (реш. 605)
FIGURE_PAGES = 0.45                 # средняя доля страницы под рисунок с подписью (по курсовой и практике)
VOLUME = "Объём основной части (оценка)"
COMMENT_RE = re.compile(r"<!--.*?-->")          # маркеры econ:begin/econ:end главы 5 (economics.py)


def load_module(name, path):
    sys.dont_write_bytecode = True       # без __pycache__ в чужих каталогах
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module      # dataclass ищет модуль класса в sys.modules
    spec.loader.exec_module(module)
    return module


class _Uncommented:
    """Источник без HTML-комментариев: строка-комментарий становится пустой, номера строк сохраняются."""

    def __init__(self, path):
        self._path = path
        self.name = path.name

    def read_text(self, encoding="utf-8"):
        lines = self._path.read_text(encoding=encoding).split("\n")
        return "\n".join(COMMENT_RE.sub("", ln) for ln in lines)


def install_comment_filter(bd):
    """Маркеры <!-- econ:… --> не должны попасть в docx и разорвать пару «подпись — таблица»."""
    original = bd.parse_file

    def parse_file(path, report):
        return original(_Uncommented(path), report)

    bd.parse_file = parse_file


def block_chars(bd, b):
    """Знаки блока без разметки — та же формула, что check_volume генератора курсовой."""
    if b.kind in ("para", "heading"):
        return len(bd.plain_text(b.text))
    if b.kind == "list":
        return sum(len(bd.plain_text(t)) + len(mk) + 1 for mk, t, _ in b.items)
    if b.kind == "table":
        n = sum(len(bd.plain_text(c)) for row in [b.header] + b.rows for c in row)
        return n + (len(bd.plain_text(b.caption.text)) if b.caption else 0)
    if b.kind == "code":
        return sum(len(x) for x in b.code)
    if b.kind == "figure":
        return len(b.text)
    return 0


def is_main_part(name):
    """Основная часть: 00-введение … 06-заключение; источники (99) и приложения — вне счёта."""
    return name[:2].isdigit() and not name.startswith("99")


def check_main_volume(bd, docs, report, *, final):
    pages, chars, figs = 0.0, 0, 0
    for name, blocks in docs:
        if not is_main_part(name):
            continue
        c = sum(block_chars(bd, b) for b in blocks)
        f = sum(1 for b in blocks if b.kind == "figure")
        p = c / bd.CHARS_PER_PAGE + f * FIGURE_PAGES
        report.add(VOLUME, f"{name}: ≈ {p:.1f} стр. (знаков {c:,}".replace(",", " ") + f", рисунков {f})")
        pages, chars, figs = pages + p, chars + c, figs + f
    line = (f"итого ≈ {pages:.1f} стр. (текст ≈ {chars / bd.CHARS_PER_PAGE:.1f} стр. по {bd.CHARS_PER_PAGE} знаков "
            f"+ {figs} рис. × {FIGURE_PAGES}); цель {VOLUME_MIN}–{VOLUME_MAX} стр.")
    inside = VOLUME_MIN <= pages <= VOLUME_MAX
    report.add(VOLUME, line, "info" if inside else ("error" if final else "warn"))
    return pages


def regress(report):
    """Курсовая и практика должны по-прежнему проходить свои генераторы (реш. 627)."""
    py = sys.executable
    for label, cmd in (("курсовая", [py, "-I", str(ROOT / "tools/coursework/build_docx.py"), "--check", "--strict"]),
                       ("практика", [py, "-I", str(PRACTICE), "--check", "--strict"])):
        res = subprocess.run(cmd, capture_output=True, text=True, cwd=ROOT)
        tail = next((ln for ln in reversed(res.stdout.splitlines()) if ln.startswith("Итого")), "нет итога")
        report.add("Регресс генераторов", f"{label}: rc={res.returncode}; {tail}",
                   "info" if res.returncode == 0 else "error")


def main():
    pr = load_module("rf_build_report", PRACTICE)
    bd = pr.load_generator()
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--check", action="store_true", help="только проверки, docx не собирать")
    ap.add_argument("--src", type=Path, default=SRC, help="каталог исходников (по умолчанию docs/diploma)")
    ap.add_argument("--out", type=Path, default=None, help=f"путь к docx (по умолчанию <src>/{OUT_NAME})")
    ap.add_argument("--strict", action="store_true", help="код возврата 1 при ошибках в отчёте")
    ap.add_argument("--final", action="store_true",
                    help="перед сдачей: [[ДАННЫЕ ПРЕДПРИЯТИЯ]], [[TODO]] и объём вне 60–80 стр. — ошибки")
    ap.add_argument("--regress", action="store_true", help="проверить и генераторы курсовой и практики")
    ap.add_argument("--title", type=Path, default=TITLE_LOCAL,
                    help="YAML с реквизитами титула (по умолчанию docs/diploma/title.local.yaml; нет — образец)")
    ap.add_argument("--work-type", default=WORK_TYPE, help=f"вид работы на титуле (по умолчанию «{WORK_TYPE}»)")
    ap.add_argument("--topic", default=TOPIC, help="тема (по умолчанию — ТЗ 16.5)")
    args = ap.parse_args()

    bd.SRC = args.src.resolve()
    bd.IMG = bd.SRC / "img"
    bd.IMG_EXTRA = (ROOT / "docs" / "practice" / "img", ROOT / "docs" / "coursework" / "img",
                    ROOT / "docs" / "experiments" / "img")   # общие рисунки К и П — без копий
    pr.install_highlight(bd)
    install_comment_filter(bd)
    out = (args.out or bd.SRC / OUT_NAME).resolve()

    report = bd.Report()
    files = bd.source_files()
    report.add("Сборка", "файлы: " + ", ".join(p.name for p in files))
    docs = [(p.name, bd.parse_file(p, report)) for p in files]
    figures, tables = bd.number_document(docs, report)
    for num, b in figures.items():
        path = bd.figure_path(b.fig_id)
        shown = str(path.relative_to(ROOT)) if path else "файла нет, в документе рамка"
        report.add("Рисунки", f"{num} {b.fig_id} ({b.file}:{b.line}) — {shown}", "info" if path else "warn")
    for num, b in tables.items():
        cap = b.caption.text if b.caption else "—"
        report.add("Таблицы", f"{num} {bd.plain_text(cap)[:70]} ({b.file}:{b.line}, строк: {len(b.rows)})")

    bd.check_refs(files, figures, tables, report)
    bd.check_sources(files, docs, report)
    bd.check_todos(files, report)
    pr.check_placeholders(bd, files, report, final=args.final)
    bd.check_layout(docs, report)
    bd.check_volume(docs, report)
    check_main_volume(bd, docs, report, final=args.final)
    if args.regress:
        regress(report)
    title_path = args.title.resolve()
    if not title_path.exists() and title_path == TITLE_LOCAL:
        report.add("Титульный лист", f"{TITLE_LOCAL.relative_to(ROOT)} нет — заглушки из образца")
        title_path = TITLE_EXAMPLE
    title = bd.load_title(title_path, report)

    if not args.check:
        try:
            bd.build_docx(docs, figures, tables, out, report, topic=args.topic.strip(),
                          work_type=args.work_type.strip(), title=title)
        except ImportError:
            report.add("Сборка", "нет python-docx: /tmp/rf-venv/bin/pip install python-docx", "error")
        report.add("Оформление", "содержание — поле TOC, Word обновит его при открытии; «Продолжение таблицы» "
                                 "ставится вручную при финальной вёрстке (как в курсовой)")
    report.print()
    return 1 if args.strict and report.errors else 0


if __name__ == "__main__":
    sys.exit(main())
