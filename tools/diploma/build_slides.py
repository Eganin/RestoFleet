"""Презентация к защите ВКР: docs/diploma/slides.md → docs/diploma/RestoFleet-defense.pptx (python-pptx, реш. 606).

Разметка slides.md:
  ## Слайд N. Заголовок         — новый слайд; N идут подряд с 1
  - тезис                       — пункт (не больше 6 на слайде); **жирный** допускается
  ![подпись](img/файл.png)      — картинка, путь от docs/diploma/ (можно ../practice/img/…); одна на слайд
  > текст                       — заметки докладчика (в поле заметок слайда)
Всё до первого «## Слайд» и строки-комментарии <!-- … --> игнорируются. Слайд 1 — титульный: заголовок — тема,
пункты — строки под ней (автор, руководитель, год).

Единый шаблон 16:9: полоса заголовка, номер слайда и тема внизу; картинка справа, если есть пункты, иначе по центру.
Проверки: 12–15 слайдов, не больше 6 пунктов на слайде, номера по порядку, все картинки существуют.

Запуск (python-pptx — из venv вне репозитория: /tmp/rf-venv/bin/pip install python-pptx):
  /tmp/rf-venv/bin/python -I tools/diploma/build_slides.py            # pptx и отчёт
  /tmp/rf-venv/bin/python -I tools/diploma/build_slides.py --check    # только проверки (python-pptx не нужен)
"""
import argparse
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
SRC_DIR = ROOT / "docs" / "diploma"
SRC = SRC_DIR / "slides.md"
OUT = SRC_DIR / "RestoFleet-defense.pptx"
FOOTER = "RestoFleet — IoT-платформа мониторинга и удалённого управления устройствами ресторанной сети"

MIN_SLIDES, MAX_SLIDES, MAX_BULLETS = 12, 15, 6
SLIDE_RE = re.compile(r"^##\s+Слайд\s+(\d+)\.\s*(.+?)\s*$")
IMG_RE = re.compile(r"^!\[([^\]]*)\]\(([^)]+)\)\s*$")
BULLET_RE = re.compile(r"^[-*]\s+(.+)$")
COMMENT_RE = re.compile(r"^\s*<!--.*-->\s*$")

# палитра шаблона (тёмно-синий «операционный центр», как в макетах консоли)
NAVY = (0x1F, 0x2A, 0x44)
ACCENT = (0x2F, 0x6F, 0xD6)
INK = (0x22, 0x22, 0x22)
MUTED = (0x6B, 0x72, 0x80)


@dataclass
class Slide:
    num: int
    title: str
    line: int
    bullets: list = field(default_factory=list)
    images: list = field(default_factory=list)      # (подпись, путь)
    notes: list = field(default_factory=list)


def parse(text):
    slides, errors = [], []
    cur = None
    for ln, raw in enumerate(text.splitlines(), 1):
        s = raw.strip()
        if not s or COMMENT_RE.match(s):
            continue
        if m := SLIDE_RE.match(s):
            cur = Slide(int(m.group(1)), m.group(2), ln)
            slides.append(cur)
            continue
        if cur is None:
            continue
        if m := IMG_RE.match(s):
            cur.images.append((m.group(1), m.group(2)))
        elif m := BULLET_RE.match(s):
            cur.bullets.append(m.group(1))
        elif s.startswith(">"):
            cur.notes.append(s.lstrip("> ").strip())
        elif raw[:1].isspace() and cur.bullets:          # продолжение пункта
            cur.bullets[-1] += " " + s
        else:
            errors.append(f"slides.md:{ln}: строка вне пункта, картинки или заметки: «{s[:60]}»")
    return slides, errors


def check(slides, base=SRC_DIR):
    errors = []
    if not MIN_SLIDES <= len(slides) <= MAX_SLIDES:
        errors.append(f"слайдов {len(slides)}, нужно {MIN_SLIDES}–{MAX_SLIDES}")
    for k, sl in enumerate(slides, 1):
        if sl.num != k:
            errors.append(f"slides.md:{sl.line}: слайд {sl.num}, ожидался {k}")
        if len(sl.bullets) > MAX_BULLETS:
            errors.append(f"slides.md:{sl.line}: слайд {sl.num} — {len(sl.bullets)} пунктов, не больше {MAX_BULLETS}")
        if len(sl.images) > 1:
            errors.append(f"slides.md:{sl.line}: слайд {sl.num} — {len(sl.images)} картинки, допускается одна")
        for _, rel in sl.images:
            if not (base / rel).resolve().is_file():
                errors.append(f"slides.md:{sl.line}: слайд {sl.num} — нет файла {rel}")
    return errors


def rgb(c):
    from pptx.dml.color import RGBColor
    return RGBColor(*c)


def add_runs(paragraph, text, size, color=INK, bold=False):
    """**жирный** внутри пункта — отдельные фрагменты."""
    from pptx.util import Pt
    for k, part in enumerate(re.split(r"\*\*", text)):
        if not part:
            continue
        run = paragraph.add_run()
        run.text = part.replace("`", "")
        run.font.size = Pt(size)
        run.font.bold = bold or k % 2 == 1
        run.font.color.rgb = rgb(color)


def build(slides, out, base=SRC_DIR):
    from pptx import Presentation
    from pptx.enum.shapes import MSO_SHAPE
    from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
    from pptx.util import Inches, Pt

    prs = Presentation()
    prs.slide_width, prs.slide_height = Inches(13.333), Inches(7.5)
    blank = prs.slide_layouts[6]
    W, H = prs.slide_width, prs.slide_height

    def bar(slide, top, height, color):
        shp = slide.shapes.add_shape(MSO_SHAPE.RECTANGLE, 0, top, W, height)
        shp.fill.solid()
        shp.fill.fore_color.rgb = rgb(color)
        shp.line.fill.background()
        return shp

    def textbox(slide, x, y, w, h):
        tf = slide.shapes.add_textbox(x, y, w, h).text_frame
        tf.word_wrap = True
        return tf

    def picture(slide, path, x, y, w, h):
        from PIL import Image
        with Image.open(path) as im:
            iw, ih = im.size
        scale = min(w / iw, h / ih)
        pw, ph = int(iw * scale), int(ih * scale)
        slide.shapes.add_picture(str(path), x + (w - pw) // 2, y + (h - ph) // 2, pw, ph)

    for sl in slides:
        slide = prs.slides.add_slide(blank)
        if sl.num == 1:
            bar(slide, 0, H, NAVY)
            bar(slide, Inches(4.35), Inches(0.08), ACCENT)
            tf = textbox(slide, Inches(0.9), Inches(1.4), W - Inches(1.8), Inches(2.8))
            tf.vertical_anchor = MSO_ANCHOR.BOTTOM
            add_runs(tf.paragraphs[0], sl.title, 34, color=(0xFF, 0xFF, 0xFF), bold=True)
            tf = textbox(slide, Inches(0.9), Inches(4.7), W - Inches(1.8), Inches(2.2))
            for k, b in enumerate(sl.bullets):
                p = tf.paragraphs[0] if k == 0 else tf.add_paragraph()
                add_runs(p, b, 18, color=(0xDD, 0xE3, 0xEE))
        else:
            bar(slide, 0, Inches(1.05), NAVY)
            tf = textbox(slide, Inches(0.6), Inches(0.12), W - Inches(1.2), Inches(0.85))
            tf.vertical_anchor = MSO_ANCHOR.MIDDLE
            add_runs(tf.paragraphs[0], sl.title, 28, color=(0xFF, 0xFF, 0xFF), bold=True)
            top, bottom = Inches(1.35), H - Inches(0.6)
            img = sl.images[0] if sl.images else None
            if sl.bullets:
                text_w = Inches(5.9) if img else W - Inches(1.2)
                tf = textbox(slide, Inches(0.6), top, text_w, bottom - top)
                for k, b in enumerate(sl.bullets):
                    p = tf.paragraphs[0] if k == 0 else tf.add_paragraph()
                    p.space_after = Pt(10)
                    add_runs(p, "• " + b, 20 if img else 22)
                if img:
                    picture(slide, (base / img[1]).resolve(), Inches(6.7), top, Inches(6.1), bottom - top)
            elif img:
                picture(slide, (base / img[1]).resolve(), Inches(0.6), top, W - Inches(1.2), bottom - top)
            tf = textbox(slide, Inches(0.6), H - Inches(0.5), W - Inches(2.0), Inches(0.4))
            add_runs(tf.paragraphs[0], FOOTER, 10, color=MUTED)
            tf = textbox(slide, W - Inches(1.3), H - Inches(0.5), Inches(0.8), Inches(0.4))
            tf.paragraphs[0].alignment = PP_ALIGN.RIGHT
            add_runs(tf.paragraphs[0], str(sl.num), 12, color=MUTED, bold=True)
        if sl.notes:
            slide.notes_slide.notes_text_frame.text = "\n".join(sl.notes)
    prs.save(str(out))


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--src", type=Path, default=SRC)
    ap.add_argument("--out", type=Path, default=OUT)
    ap.add_argument("--check", action="store_true", help="только проверки, pptx не собирать")
    args = ap.parse_args(argv)
    slides, errors = parse(args.src.read_text(encoding="utf-8"))
    errors += check(slides, args.src.resolve().parent)
    for sl in slides:
        print(f"  {sl.num:2}. {sl.title} — пунктов {len(sl.bullets)}, картинок {len(sl.images)}")
    for e in errors:
        print("ОШИБКА: " + e)
    if not errors and not args.check:
        try:
            build(slides, args.out, args.src.resolve().parent)
        except ImportError:
            print("ОШИБКА: нет python-pptx: /tmp/rf-venv/bin/pip install python-pptx")
            return 1
        print(f"записано: {args.out}")
    print(f"Итого: слайдов {len(slides)}, ошибок {len(errors)}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
