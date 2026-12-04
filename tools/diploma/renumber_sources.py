"""Перенумерация списка источников ВКР по порядку первого упоминания (ГОСТ 7.32, 6.16; реш. 734).

Список — docs/diploma/99-sources.md (нумерованный список «N. описание»). Номера в тексте — [n], [n; m], [a–b]
(как в генераторе курсовой). Порядок упоминания — тот же, что проверяет build_thesis.py: файлы основной части
по имени, затем приложения; код, подписи, заголовки и [[TODO]] не учитываются. Источники без ссылок остаются
в конце списка в прежнем порядке (генератор предупредит о них).

Новые источники можно добавить с любыми ещё не занятыми номерами прямо в 99-sources.md или файлами --add
(строки «N. описание»): номер N в тексте должен совпадать с номером в добавляемом файле.

Запуск (stdlib; генератор курсовой импортируется только для разбора текста):
  python3 -I tools/diploma/renumber_sources.py --check            # код 1, если порядок нарушен
  python3 -I tools/diploma/renumber_sources.py                    # перенумеровать список и ссылки
  python3 -I tools/diploma/renumber_sources.py --add new.md       # + дописать источники из файла
"""
import argparse
import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "diploma"
GENERATOR = ROOT / "tools" / "coursework" / "build_docx.py"
ITEM_RE = re.compile(r"^(\d+)\.\s+(.*\S)\s*$")


def load_generator():
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("rf_build_docx_renum", GENERATOR)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    return module


def read_list(path):
    head, items = [], {}
    for line in path.read_text(encoding="utf-8").splitlines():
        m = ITEM_RE.match(line.strip())
        if m:
            n = int(m.group(1))
            if n in items:
                raise SystemExit(f"{path.name}: номер {n} повторяется")
            items[n] = m.group(2)
        elif not items:
            head.append(line)
    return head, items


def first_mentions(bd, files):
    order = []
    for path in files:
        if path.name.startswith("99"):
            continue
        for _, text in bd.plain_lines(path):
            for m in bd.CITE_RE.finditer(text):
                for n in bd.expand_cite(m.group(1)):
                    if n not in order:
                        order.append(n)
    return order


def format_cite(nums):
    """[3; 4; 5] → [3–5], [7; 9] → [7; 9]: диапазон только для подряд идущих номеров (≥ 3)."""
    nums = sorted(set(nums))
    parts, k = [], 0
    while k < len(nums):
        j = k
        while j + 1 < len(nums) and nums[j + 1] == nums[j] + 1:
            j += 1
        parts.append(f"{nums[k]}–{nums[j]}" if j - k >= 2 else "; ".join(str(x) for x in nums[k:j + 1]))
        k = j + 1
    return "[" + "; ".join(parts) + "]"


def rewrite(bd, text, mapping):
    """Заменить номера в [..] вне блоков и фрагментов кода и вне строк [[FIG]]/заголовков."""
    out, in_code = [], False
    for line in text.split("\n"):
        s = line.strip()
        if s.startswith("```"):
            in_code = not in_code
            out.append(line)
            continue
        if in_code or s.startswith("[[FIG:") or s.startswith("#"):
            out.append(line)
            continue
        pieces = re.split(r"(`[^`]*`)", line)
        for k in range(0, len(pieces), 2):
            pieces[k] = bd.CITE_RE.sub(lambda m: format_cite([mapping.get(n, n) for n in bd.expand_cite(m.group(1))]),
                                       pieces[k])
        out.append("".join(pieces))
    return "\n".join(out)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--src", type=Path, default=SRC)
    ap.add_argument("--add", type=Path, action="append", default=[], help="файл со строками «N. описание»")
    ap.add_argument("--check", action="store_true", help="ничего не писать; код 1, если нужна перенумерация")
    args = ap.parse_args(argv)
    bd = load_generator()
    bd.SRC = args.src.resolve()
    list_path = bd.SRC / "99-sources.md"
    head, items = read_list(list_path)
    for extra in args.add:
        _, more = read_list(extra)
        clash = sorted(set(more) & set(items))
        if clash:
            raise SystemExit(f"{extra}: номера уже заняты: {clash}")
        items.update(more)
    files = bd.source_files()
    order = first_mentions(bd, files)
    missing = [n for n in order if n not in items]
    if missing:
        raise SystemExit(f"в тексте есть ссылки на номера без описания: {missing}")
    new_order = order + [n for n in items if n not in order]
    mapping = {old: k for k, old in enumerate(new_order, 1)}
    changed = any(old != new for old, new in mapping.items()) or bool(args.add)
    print(f"источников {len(items)}, упомянуто {len(order)}, без ссылок {len(items) - len(order)}; "
          f"{'нужна перенумерация' if changed else 'порядок соблюдён'}")
    if args.check:
        return 1 if changed else 0
    if not changed:
        return 0
    for path in files:
        if path.name.startswith("99"):
            continue
        text = path.read_text(encoding="utf-8")
        new = rewrite(bd, text, mapping)
        if new != text:
            path.write_text(new, encoding="utf-8")
            print(f"ссылки: {path.name}")
    body = [f"{mapping[old]}. {items[old]}" for old in new_order]
    head_text = "\n".join(head).rstrip("\n")
    list_path.write_text(head_text + "\n\n" + "\n".join(body) + "\n", encoding="utf-8")
    print(f"список: {list_path.name}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
