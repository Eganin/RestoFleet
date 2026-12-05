"""Сборка пояснительной записки ВКР из docs/diploma/*.md в docx тем же генератором, что курсовая и практика (реш. 605, 627).

Оформление, разбор разметки и проверки (рисунки, таблицы, ссылки, источники, [[TODO]]) — tools/coursework/build_docx.py;
заглушки [[ДАННЫЕ ПРЕДПРИЯТИЯ: …]], запрет ООО «Имя» и режим --final — tools/practice/build_report.py. Оба импортируются
как модули и не меняются. Здесь добавлены:
  - умолчания ВКР: --src docs/diploma, --out docs/diploma/RestoFleet-thesis.docx, вид работы «ВЫПУСКНАЯ
    КВАЛИФИКАЦИОННАЯ РАБОТА», тема по ТЗ 16.5, титул docs/diploma/title.local.yaml (в .gitignore), без него —
    заглушки из образца title.example.yaml;
  - оценка объёма основной части (введение, главы, заключение) в страницах по знакам и рисункам, цель 60–80 стр.:
    в черновике выход за диапазон — предупреждение, с --final — ошибка;
  - --regress: проверка, что курсовая и отчёт по практике по-прежнему проходят свои генераторы (--check --strict);
  - оформление по образцу кафедры (реш. 730–732): титул НТИ УрФУ (свой YAML-формат, title.example.yaml),
    РЕФЕРАТ перед СОДЕРЖАНИЕМ со сведениями об объёме (с. — поле NUMPAGES, рис., табл., источн., прил. — подсчётом),
    ПЕРЕЧЕНЬ СОКРАЩЕНИЙ И ОБОЗНАЧЕНИЙ после содержания (оба — не в содержании, как в образце кафедры), подписи
    «Листинг N.M — …» слева перед кодом, код — Courier New 12, интервалы заголовка 1-го уровня 0/12 пт.
    Делается обработкой готового docx (python-docx) — генератор курсовой не меняется.

Файлы: 00-abstract.md (реферат), 01-abbreviations.md (перечень сокращений) — «передние» структурные элементы,
02-intro.md … 90-conclusion.md — основная часть (объём считается по ней), 99-sources.md, appendix-*.md.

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

FRONT_BEFORE_TOC = ("00-abstract.md",)        # РЕФЕРАТ — перед СОДЕРЖАНИЕМ (ГОСТ 7.32, разд. 5)
FRONT_AFTER_TOC = ("01-abbreviations.md",)     # ПЕРЕЧЕНЬ СОКРАЩЕНИЙ И ОБОЗНАЧЕНИЙ — после СОДЕРЖАНИЯ
FRONT = FRONT_BEFORE_TOC + FRONT_AFTER_TOC
ABBREV_TITLE = "перечень сокращений и обозначений"
LISTING_RE = re.compile(r"^Листинг\s+(?:\d+|[А-ЯЁ])\.\d+\s+[—–-]\s+\S")
STATS_TOKENS = ("{стр}", "{рис}", "{табл}", "{источн}", "{прил}")
CODE_PT = 12                                   # кафедра: Courier New 12 (в курсовой 10)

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
    """Основная часть: введение … заключение; реферат, перечень сокращений, источники (99) и приложения — вне счёта."""
    return name[:2].isdigit() and not name.startswith("99") and name not in FRONT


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


# ---------- титул НТИ УрФУ (реш. 731) ----------

TITLE_FIELDS = {          # поле → заглушка; пустая строка в YAML убирает строку титула
    "ministry": "Министерство науки и высшего образования Российской Федерации",
    "university_type": "Федеральное государственное автономное образовательное учреждение высшего образования",
    "university": "«Уральский федеральный университет имени первого Президента России Б.Н. Ельцина»",
    "institute": "Нижнетагильский технологический институт (филиал)",
    "school": "Школа бакалавриата",
    "department": "Кафедра информационных технологий",
    "admit_label": "Допустить к защите в ГЭК",
    "head_position": "Зав. кафедрой ИТ",
    "head_name": "[И.О. Фамилия]",
    "admit_date": "«____»_______________20__ г.",
    "topic_lines": None,                 # список строк темы; нет — тема из --topic одной строкой
    "document": "Пояснительная записка",
    "code": "[шифр документа, например 09.03.03.ХХХХХХ.ХХХ ПЗ]",
    "signers": None,                     # список {role, name, position}
    "group": "[группа]",
    "city": "Нижний Тагил",
    "year": "[год]",
}
DEFAULT_SIGNERS = [
    {"role": "Руководитель", "name": "[И.О. Фамилия]", "position": "[должность, учёная степень, звание]"},
    {"role": "Консультант", "name": "[И.О. Фамилия]", "position": "[должность, учёная степень, звание]"},
    {"role": "Нормоконтролер", "name": "[И.О. Фамилия]", "position": "[должность]"},
    {"role": "Студент", "name": "[И.О. Фамилия]", "position": ""},
]


def load_title_nti(path, report):
    """Реквизиты титула из YAML (title.local.yaml или образец). В отчёт — только имена полей, не значения (ПДн)."""
    title = {k: v for k, v in TITLE_FIELDS.items()}
    title["signers"] = [dict(s) for s in DEFAULT_SIGNERS]
    shown = path.relative_to(ROOT) if path.is_relative_to(ROOT) else path
    try:
        import yaml
    except ImportError:
        report.add("Титульный лист", "нет PyYAML: /tmp/rf-venv/bin/pip install PyYAML", "error")
        return title
    try:
        data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
    except (OSError, yaml.YAMLError) as e:
        report.add("Титульный лист", f"{shown}: не прочитан ({type(e).__name__})", "error")
        return title
    if not isinstance(data, dict):
        report.add("Титульный лист", f"{shown}: ожидался словарь «поле: значение»", "error")
        return title
    for key, value in data.items():
        if key not in TITLE_FIELDS:
            report.add("Титульный лист", f"{shown}: неизвестное поле «{key}» (допустимы: {', '.join(TITLE_FIELDS)})",
                       "error")
        elif key == "topic_lines":
            if not (isinstance(value, list) and all(isinstance(x, str) for x in value)):
                report.add("Титульный лист", f"{shown}: topic_lines — список строк", "error")
            else:
                title[key] = [x.strip() for x in value if x.strip()]
        elif key == "signers":
            ok = isinstance(value, list) and all(isinstance(x, dict) and set(x) <= {"role", "name", "position"}
                                                 and "role" in x for x in value)
            if not ok:
                report.add("Титульный лист", f"{shown}: signers — список {{role, name, position}}", "error")
            else:
                title[key] = [{"role": str(x["role"]).strip(), "name": str(x.get("name") or "").strip(),
                               "position": str(x.get("position") or "").strip()} for x in value]
        elif value is None or isinstance(value, (dict, list, bool)):
            report.add("Титульный лист", f"{shown}: поле «{key}» — нужна строка", "error")
        else:
            title[key] = str(value).strip()
    left = [k for k, v in title.items() if isinstance(v, str) and v.startswith("[")]
    left += [f"signers.{s['role']}" for s in title["signers"] if "[" in s["name"] + s["position"]]
    report.add("Титульный лист", f"реквизиты из {shown}; заглушки остались: {', '.join(left) or 'нет'}")
    return title


# ---------- обработка готового docx (реш. 731, 732) ----------

def front_blocks(docs, names, report):
    """Блоки «передних» элементов: заголовок 1-го уровня и абзацы (другие виды блоков — ошибка разметки)."""
    out = []
    for name, blocks in docs:
        if name not in names:
            continue
        for b in blocks:
            if b.kind not in ("heading", "para") or (b.kind == "heading" and b.level != 1):
                report.add("Разметка", f"{name}:{b.line}: в реферате и перечне сокращений — только заголовок "
                                       f"1-го уровня и абзацы", "error")
                continue
            out.append((name, b))
    return out


def postprocess(bd, path, title, topic, work_type, front, stats, report):
    from docx import Document
    from docx.enum.text import WD_ALIGN_PARAGRAPH, WD_BREAK, WD_COLOR_INDEX, WD_TAB_ALIGNMENT
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    from docx.shared import Cm, Pt

    doc = Document(str(path))
    body = doc.element.body
    styles = doc.styles

    # интервалы кафедры: заголовок 1-го уровня — перед 0, после 12 пт; 2-го — 12/6 (уже так)
    for name in ("Heading 1", "RF Structural"):
        styles[name].paragraph_format.space_before = Pt(0)
        styles[name].paragraph_format.space_after = Pt(12)
    st = styles.add_style("RF Abbrev", styles["RF Body"].type)
    st.base_style = styles["RF Body"]
    st.paragraph_format.first_line_indent = Cm(0)
    st.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT

    toc_head = next(p for p in doc.paragraphs
                    if p.style.name == "RF Structural" and p.text.strip() == "СОДЕРЖАНИЕ")

    def new_par(style, before_el, text="", *, size=None, bold=False, align=None, mark=False):
        p = doc.add_paragraph(style=styles[style])
        if text:
            r = p.add_run(text)
            r.bold = bold or None
            if size:
                r.font.size = Pt(size)
            if mark:
                r.font.highlight_color = WD_COLOR_INDEX.YELLOW
        if align is not None:
            p.alignment = align
        before_el.addprevious(p._p)
        return p

    def field_run(p, instr, placeholder):
        for kind in ("begin", None, "separate", "text", "end"):
            r = p.add_run()
            if kind == "text":
                r.text = placeholder
            elif kind is None:
                it = OxmlElement("w:instrText")
                it.set(qn("xml:space"), "preserve")
                it.text = f" {instr} "
                r._r.append(it)
            else:
                el = OxmlElement("w:fldChar")
                el.set(qn("w:fldCharType"), kind)
                if kind == "begin":
                    el.set(qn("w:dirty"), "true")
                r._r.append(el)

    # --- титул: всё до СОДЕРЖАНИЯ генератора курсовой заменяется титулом НТИ УрФУ ---
    for el in list(body):
        if el is toc_head._p:
            break
        body.remove(el)
    t = title
    C, L = WD_ALIGN_PARAGRAPH.CENTER, WD_ALIGN_PARAGRAPH.LEFT
    for key in ("ministry", "university_type", "university", "institute", "school", "department"):
        if t[key]:
            new_par("RF Title", toc_head._p, t[key], size=12)
    admit = [t["admit_label"], t["head_position"], f"_____________ {t['head_name']}".rstrip(), t["admit_date"]]
    for k, line in enumerate(x for x in admit if x.strip("_ ")):
        p = new_par("RF Title", toc_head._p, line, align=L)
        p.paragraph_format.line_spacing = 1.5
        if k == 0:
            p.paragraph_format.space_before = Pt(36)
    lines = t["topic_lines"] or [topic.replace("„", "«").replace("“", "»")]
    for k, line in enumerate(lines):
        p = new_par("RF Title", toc_head._p, line, size=16, bold=True)
        if k == 0:
            p.paragraph_format.space_before = Pt(42)
    for k, line in enumerate(x for x in (work_type, t["document"], t["code"]) if x):
        p = new_par("RF Title", toc_head._p, line)
        if k == 0:
            p.paragraph_format.space_before = Pt(24)
    for k, s in enumerate(t["signers"]):
        p = new_par("RF Title", toc_head._p, align=L)
        p.paragraph_format.tab_stops.add_tab_stop(Cm(11.25), WD_TAB_ALIGNMENT.LEFT)   # как 7 табуляций образца
        p.paragraph_format.space_before = Pt(30 if k == 0 else 10)
        p.add_run(f"{s['role']}\t{s['name']}")
        if s["position"]:
            q = new_par("RF Title", toc_head._p, s["position"], align=L)
            q.paragraph_format.left_indent = Cm(6)
        if s["role"].lower().startswith("студент") and t["group"]:
            q = new_par("RF Title", toc_head._p, f"Группа {t['group']}", align=L)
            q.paragraph_format.left_indent = Cm(6)
    p = new_par("RF Title", toc_head._p, " ".join(x for x in (t["city"],) if x))
    if t["year"]:
        p.add_run().add_break(WD_BREAK.LINE)
        p.add_run(t["year"])
    ppr = p._p.get_or_add_pPr()
    fr = OxmlElement("w:framePr")
    for k2, v2 in (("w", bd.TEXT_W_TWIPS), ("wrap", "around"), ("vAnchor", "margin"), ("hAnchor", "margin"),
                   ("xAlign", "center"), ("yAlign", "bottom")):
        fr.set(qn(f"w:{k2}"), str(v2))
    ppr.insert(1 if ppr.find(qn("w:pStyle")) is not None else 0, fr)

    # --- реферат (перед СОДЕРЖАНИЕМ) и перечень сокращений (перед первым заголовком основной части) ---
    first_main = next(p for p in doc.paragraphs if p.style.name == "Heading 1")
    marks_re = re.compile(r"\[\[[^\]]*\]\]")
    counts = {"front": 0}

    def fill(text):
        for tok, val in stats.items():
            text = text.replace(tok, str(val))
        return text

    in_abstract_kw = [False]
    for name, b in front:
        anchor = toc_head._p if name in FRONT_BEFORE_TOC else first_main._p
        if b.kind == "heading":
            new_par("RF Structural", anchor, bd.plain_text(b.text).upper())
            in_abstract_kw[0] = name in FRONT_BEFORE_TOC
            continue
        counts["front"] += 1
        style = "RF Abbrev" if name in FRONT_AFTER_TOC and " — " in b.text else "RF Body"   # 6.15: без отступа
        p = new_par(style, anchor)
        text = fill(b.text)
        pos = 0
        for m in list(marks_re.finditer(text)) + [None]:
            chunk = text[pos:m.start()] if m else text[pos:]
            parts = chunk.split("{стр}")
            for k, part in enumerate(parts):
                if part:
                    p.add_run(bd.plain_text(part))
                if k < len(parts) - 1:
                    field_run(p, "NUMPAGES", "?")
            if m:
                r = p.add_run(m.group(0))
                r.font.highlight_color = WD_COLOR_INDEX.YELLOW
                pos = m.end()
        if name in FRONT_BEFORE_TOC and text.isupper() and in_abstract_kw[0]:
            p.paragraph_format.first_line_indent = Cm(0)       # ключевые слова: прописными, без отступа (6.12.2)
            p.paragraph_format.alignment = WD_ALIGN_PARAGRAPH.LEFT
            put = p._p.get_or_add_pPr()
            el = OxmlElement("w:suppressAutoHyphens")
            put.insert(1, el)

    # --- листинги: подпись «Листинг N.M — …» слева, без отступа, держится с кодом ---
    listings = 0
    for p in doc.paragraphs:
        if p.style.name == "RF Body" and LISTING_RE.match(p.text):
            p.style = styles["RF Table Caption"]
            listings += 1

    doc.save(str(path))
    report.add("Оформление кафедры", f"титул НТИ УрФУ; реферат перед содержанием, перечень сокращений после него "
                                     f"(абзацев: {counts['front']}); подписей листингов: {listings}; объём в "
                                     f"реферате: {', '.join(f'{k} = {v}' for k, v in stats.items())}, "
                                     f"с. — поле NUMPAGES")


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
    bd.STRUCTURAL = set(bd.STRUCTURAL) | {ABBREV_TITLE}
    bd.CODE_PT = CODE_PT                                             # стиль RF Code читает глобал при сборке
    bd.CODE_LINE_CHARS = int(bd.TEXT_W_MM / 25.4 * 72 / (CODE_PT * 0.6))   # 64 знака при 12 пт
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
    n_sources = bd.check_sources(files, docs, report)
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
    title = load_title_nti(title_path, report)
    front = front_blocks(docs, FRONT, report)
    appendices = sum(1 for _, blocks in docs for b in blocks
                     if b.kind == "heading" and b.level == 1 and bd.heading_kind(b.text) == "appendix")
    stats = {"{рис}": len(figures), "{табл}": len(tables), "{источн}": n_sources, "{прил}": appendices}
    if not any(name in FRONT_BEFORE_TOC for name, _ in docs):
        report.add("Структура", "нет 00-abstract.md (РЕФЕРАТ)", "error")

    if not args.check:
        try:
            body = [(name, blocks) for name, blocks in docs if name not in FRONT]
            bd.build_docx(body, figures, tables, out, report, topic=args.topic.strip(),
                          work_type=args.work_type.strip(), title={})
            postprocess(bd, out, title, args.topic.strip(), args.work_type.strip(), front, stats, report)
        except ImportError:
            report.add("Сборка", "нет python-docx: /tmp/rf-venv/bin/pip install python-docx", "error")
        report.add("Оформление", "содержание — поле TOC, Word обновит его при открытии; «Продолжение таблицы» "
                                 "ставится вручную при финальной вёрстке (как в курсовой)")
    report.print()
    return 1 if args.strict and report.errors else 0


if __name__ == "__main__":
    sys.exit(main())
