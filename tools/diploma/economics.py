"""Экономическое обоснование ВКР (подраздел 4.3): расчёт по economics_inputs.json и таблицы в docs/diploma/40-organization.md (реш. 607).

Только стандартная библиотека. Таблицы пишутся между маркерами
    <!-- econ:begin <id> -->
    …
    <!-- econ:end -->
и только туда: текст главы вокруг маркеров скрипт не трогает. Подпись «Таблица 4.N — …» стоит в тексте главы над
маркером; build_thesis.py убирает строки-комментарии до разбора, поэтому подпись и таблица остаются рядом.

Модель:
  ставка в час с взносами = зарплата · (1 + взносы + травматизм) / фонд часов в месяц;
  затраты на разработку  = зарплата по трудоёмкости + страховые взносы (с предельной базой) + амортизация
                           компьютера + накладные + лицензии + внедрение (установка агента на каждом устройстве);
  затраты на владение    = VPS (наибольший из тарифов) · 12 + домен + TLS + сопровождение · 12;
  эффект А (прямой)      = (обращения · сэкономленное время диагностики + повторные обращения при общем отказе)
                           · ставка инженера поддержки · 12;
  эффект Б               = А + сокращение потерь ресторанов от простоя за счёт раннего обнаружения (косвенный);
  NPV = Σ CF_t / (1 + r)^t, t = 0…H, CF_0 = −затраты на разработку и внедрение, CF_t = эффект − владение;
  срок окупаемости — простой и дисконтированный; PI — индекс доходности; точка безубыточности — наименьшее
  число ресторанов, при котором NPV за горизонт ≥ 0.

Запуск:
  python3 -I tools/diploma/economics.py            # пересчитать и записать таблицы в 40-organization.md
  python3 -I tools/diploma/economics.py --check    # код 1, если таблицы в главе устарели
  python3 -I tools/diploma/economics.py --print    # только напечатать итоги
  python3 -I -m unittest discover -s tools/diploma -p 'test_*.py'
"""
import argparse
import json
import math
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
INPUTS = HERE / "economics_inputs.json"
CHAPTER = ROOT / "docs" / "diploma" / "40-organization.md"
LABOR_TABLE = "4.5"          # номер таблицы «Трудоёмкость по этапам» в главе 4 (ссылка из таблицы исходных данных)

NBSP = " "
MINUS = "−"
BLOCK_RE = re.compile(r"(<!-- econ:begin (?P<id>[\w-]+) -->\n)(?P<body>.*?)(<!-- econ:end -->)", re.S)
KIND = {"open": "открытые данные", "author": "оценка автора", "enterprise": "данные предприятия",
        "assumption": "допущение"}
PAYBACK_LIMIT = 10          # лет: дальше срок окупаемости не ищется


# ---------- входы ----------

def load_inputs(path=INPUTS):
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    return data


def values(data, **override):
    """Плоский словарь значений: вложенные (по этапам, по провайдерам) остаются словарями."""
    v = {k: p["value"] for k, p in data["params"].items()}
    v.update(override)
    return v


# ---------- расчёт ----------

def insurance(wages, v):
    """Страховые взносы с суммы выплат одному работнику за год: тариф в пределах базы и сверх неё + травматизм."""
    within = min(wages, v["insurance_base_limit"])
    above = max(0.0, wages - v["insurance_base_limit"])
    return within * v["insurance_rate"] + above * v["insurance_rate_above"] + wages * v["injury_rate"]


def loaded_rate(salary_month, v):
    """Стоимость часа с взносами (выплаты в пределах предельной базы)."""
    return salary_month * (1 + v["insurance_rate"] + v["injury_rate"]) / v["hours_per_month"]


def dev_cost(v):
    hourly = v["dev_salary_month"] / v["hours_per_month"]
    stages = [(name, h, h * hourly) for name, h in v["dev_hours"].items()]
    hours = sum(h for _, h, _ in stages)
    wages = hours * hourly
    ins = insurance(wages, v)
    amort = v["equipment_cost"] / (v["equipment_life_months"] * v["hours_per_month"]) * hours
    overhead = wages * v["overhead_rate"]
    devices = v["restaurants"] * v["devices_per_restaurant"]
    rollout = devices * v["install_minutes_per_device"] / 60 * loaded_rate(v["support_salary_month"], v)
    total = wages + ins + amort + overhead + v["license_cost"] + rollout
    return {"stages": stages, "hours": hours, "wages": wages, "insurance": ins, "amortization": amort,
            "overhead": overhead, "licenses": v["license_cost"], "rollout": rollout, "devices": devices,
            "development": total - rollout, "total": total}


def own_cost(v):
    vps = max(v["vps_month"].values()) * 12
    maint = v["maintenance_hours_month"] * 12 * loaded_rate(v["dev_salary_month"], v)
    total = vps + v["domain_year"] + v["tls_year"] + maint
    return {"vps": vps, "domain": v["domain_year"], "tls": v["tls_year"], "maintenance": maint, "total": total}


def effect(v):
    rate = loaded_rate(v["support_salary_month"], v)
    incidents = v["restaurants"] * v["incidents_per_restaurant_month"]
    diag_h = incidents * (v["diag_minutes_as_is"] - v["diag_minutes_to_be"]) / 60
    dup_calls = v["global_outages_month"] * v["outage_restaurant_share"] * v["restaurants"]
    dup_h = dup_calls * v["call_minutes"] / 60
    downtime_h = incidents * v["affected_share"] * v["detection_gain_minutes"] / 60
    direct = (diag_h + dup_h) * rate * 12
    indirect = downtime_h * v["loss_per_hour"] * 12
    return {"rate": rate, "incidents": incidents, "diag_h": diag_h, "dup_calls": dup_calls, "dup_h": dup_h,
            "downtime_h": downtime_h, "direct": direct, "indirect": indirect, "total": direct + indirect}


def npv(flows, rate):
    return sum(cf / (1 + rate) ** t for t, cf in enumerate(flows))


def payback(invest, annual, rate=0.0, limit=PAYBACK_LIMIT):
    """Срок окупаемости в годах (с дробной частью); rate > 0 — дисконтированный. None — не окупается за limit лет."""
    if annual <= 0:
        return None
    left = invest
    for t in range(1, limit + 1):
        step = annual / (1 + rate) ** t
        if step >= left:
            return t - 1 + left / step
        left -= step
    return None


def variant(invest, annual_effect, own, v):
    annual = annual_effect - own
    h = v["horizon_years"]
    flows = [-invest] + [annual] * h
    disc = [cf / (1 + v["discount_rate"]) ** t for t, cf in enumerate(flows)]
    pv_in = sum(disc[1:])
    return {"annual": annual, "flows": flows, "disc": disc, "npv": sum(disc),
            "pi": pv_in / invest if invest else math.inf,
            "payback": payback(invest, annual), "dpayback": payback(invest, annual, v["discount_rate"])}


def compute(v):
    d, o, e = dev_cost(v), own_cost(v), effect(v)
    a = variant(d["total"], e["direct"], o["total"], v)
    b = variant(d["total"], e["total"], o["total"], v)
    return {"dev": d, "own": o, "effect": e, "a": a, "b": b}


def break_even(v, key, limit=10000):
    """Наименьшее число ресторанов, при котором NPV варианта key ≥ 0; None — нет до limit."""
    def ok(n):
        return compute(dict(v, restaurants=n))[key]["npv"] >= 0
    if not ok(limit):
        return None
    lo, hi = 1, limit
    while lo < hi:
        mid = (lo + hi) // 2
        if ok(mid):
            hi = mid
        else:
            lo = mid + 1
    return lo


# ---------- форматирование ----------

def rub(x):
    s = f"{abs(round(x)):,}".replace(",", NBSP)
    return (MINUS if round(x) < 0 else "") + s


def num(x, digits=1):
    s = f"{x:.{digits}f}".replace(".", ",")
    return s.replace("-", MINUS)


def pct(x):
    s = f"{x * 100:.1f}".rstrip("0").rstrip(".").replace(".", ",")
    return s + NBSP + "%"


def plural(n, forms):
    """forms = ('год', 'года', 'лет'): 1 год, 3 года, 5 лет."""
    n = abs(int(n))
    if n % 10 == 1 and n % 100 != 11:
        return forms[0]
    if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14:
        return forms[1]
    return forms[2]


def years(x):
    if x is None:
        return f"более {PAYBACK_LIMIT} лет"
    return num(x) + " года"


def fmt_value(p):
    val, unit = p["value"], p["unit"]
    if isinstance(val, dict):
        if unit == "ч":
            return f"{rub(sum(val.values()))} ч (таблица {LABOR_TABLE})"
        return " / ".join(rub(x) for x in val.values()) + f" {unit} ({' / '.join(val)})"
    if unit == "доля":
        return pct(val)
    if unit == "доля ФОТ":
        return pct(val) + " ФОТ"
    if unit == "доля/год":
        return pct(val) + " в год"
    if unit == "лет":
        return f"{val} {plural(val, ('год', 'года', 'лет'))}"
    if isinstance(val, float) and not val.is_integer():
        return f"{num(val)} {unit}"
    return f"{rub(val)} {unit}"


def mark(p):
    if p["kind"] == "enterprise":
        return f"пример; [[ДАННЫЕ ПРЕДПРИЯТИЯ: {p['note']}]]"
    if p.get("todo"):
        return f"{p['source']}; [[TODO проверить: {p['note']}]]"
    return p["source"]


# Строки таблицы открытых данных (inputs-open): однотипные параметры сведены в одну строку, чтобы таблица была
# короче; значения — из economics_inputs.json, заглушки [[TODO проверить]] — у каждого параметра, где todo = true.
# Каждый параметр, кроме данных предприятия, входит ровно в одну строку (проверяет test_economics.py).
# (подпись строки, параметры, основание; None — подпись или источник первого параметра)
OPEN_ROWS = [
    ("Среднемесячная заработная плата разработчика ПО", ["dev_salary_month"], "Росстат, раздел J ОКВЭД 2"),
    ("Среднемесячный фонд рабочего времени", ["hours_per_month"], "40-часовая неделя (ТК РФ, ст. 91)"),
    ("Страховые взносы: тариф в пределах предельной базы / сверх неё", ["insurance_rate", "insurance_rate_above"],
     "НК РФ, ст. 425"),
    (None, ["insurance_base_limit"], "Постановление Правительства РФ № 1705"),
    ("Взносы на страхование от несчастных случаев (I класс)", ["injury_rate"], "Федеральный закон № 179-ФЗ"),
    (None, ["dev_hours"], "журнал работ автора"),
    ("Компьютер разработчика: стоимость / срок линейной амортизации", ["equipment_cost", "equipment_life_months"],
     "оценка автора; допущение"),
    ("Накладные расходы / лицензии на программные средства", ["overhead_rate", "license_cost"],
     "допущение; свободные средства разработки"),
    ("Аренда VPS 4 vCPU / 8 ГБ (в расчёте — наибольший тариф)", ["vps_month"], "тарифы провайдеров"),
    ("Домен .ru / сертификат TLS в год", ["domain_year", "tls_year"], "тарифы регистраторов; Let's Encrypt"),
    ("Сопровождение платформы по ставке разработчика", ["maintenance_hours_month"], "допущение"),
    ("Установка агента / диагностика с карточкой инцидента / повторное обращение / сокращение простоя",
     ["install_minutes_per_device", "diag_minutes_to_be", "call_minutes", "detection_gain_minutes"],
     "допущения"),
    ("Ставка дисконтирования / горизонт расчёта", ["discount_rate", "horizon_years"],
     "ключевая ставка Банка России; допущение"),
]


def open_row(p, label, keys, source):
    first = p[keys[0]]
    value = " / ".join(fmt_value(p[k]) for k in keys)
    todos = "; ".join(f"[[TODO проверить: {p[k]['note']}]]" for k in keys if p[k].get("todo"))
    basis = source or first["source"]
    return [label or first["label"], value, f"{basis}; {todos}" if todos else basis]


def table(header, rows, align=None):
    align = align or ["---"] + ["---:"] * (len(header) - 1)
    lines = ["| " + " | ".join(header) + " |", "|" + "|".join(align) + "|"]
    lines += ["| " + " | ".join(str(c) for c in r) + " |" for r in rows]
    return "\n".join(lines)


def tables(data, res, sens):
    p = data["params"]
    d, o, e, a, b = res["dev"], res["own"], res["effect"], res["a"], res["b"]
    v = values(data)
    out = {}
    out["inputs-open"] = table(["Показатель", "Значение", "Источник или основание"],
                               [open_row(p, label, keys, source) for label, keys, source in OPEN_ROWS],
                               ["---", "---", "---"])
    ent = [k for k, x in p.items() if x["kind"] == "enterprise"]
    out["inputs-enterprise"] = table(["Показатель", "Примерное значение в расчёте", "Что вписать"],
                                     [[p[k]["label"], fmt_value(p[k]), mark(p[k])] for k in ent],
                                     ["---", "---:", "---"])
    rows = [[name, rub(h), rub(w)] for name, h, w in d["stages"]]
    rows.append(["**Итого**", f"**{rub(d['hours'])}**", f"**{rub(d['wages'])}**"])
    out["dev-labor"] = table(["Этап", "Трудоёмкость, ч", "Заработная плата, ₽"], rows)
    ins_rate = pct(v["insurance_rate"] + v["injury_rate"])
    out["dev-cost"] = table(["Статья затрат", "Сумма, ₽", "Доля, %"], [
        ["Заработная плата разработчика", rub(d["wages"]), num(d["wages"] / d["total"] * 100)],
        [f"Страховые взносы ({ins_rate})", rub(d["insurance"]), num(d["insurance"] / d["total"] * 100)],
        ["Амортизация компьютера", rub(d["amortization"]), num(d["amortization"] / d["total"] * 100)],
        [f"Накладные расходы ({pct(v['overhead_rate'])} ФОТ)", rub(d["overhead"]),
         num(d["overhead"] / d["total"] * 100)],
        ["Лицензии на программные средства", rub(d["licenses"]), num(d["licenses"] / d["total"] * 100)],
        [f"Внедрение: установка агента на {rub(d['devices'])} устройствах", rub(d["rollout"]),
         num(d["rollout"] / d["total"] * 100)],
        ["**Итого единовременные затраты**", f"**{rub(d['total'])}**", "**100,0**"]])
    out["own-cost"] = table(["Статья затрат", "Сумма в год, ₽"], [
        ["Аренда VPS 4 vCPU / 8 ГБ", rub(o["vps"])],
        ["Домен", rub(o["domain"])],
        ["Сертификат TLS", rub(o["tls"])],
        [f"Сопровождение ({rub(v['maintenance_hours_month'])} ч в месяц)", rub(o["maintenance"])],
        ["**Итого затраты на владение**", f"**{rub(o['total'])}**"]])
    out["effect"] = table(["Составляющая эффекта", "Часов в месяц", "Сумма в год, ₽"], [
        [f"Сокращение времени диагностики ({num(e['incidents'], 0)} обращений в месяц)", num(e["diag_h"]),
         rub(e["diag_h"] * e["rate"] * 12)],
        [f"Повторные обращения при общем отказе ({num(e['dup_calls'], 0)} в месяц)", num(e["dup_h"]),
         rub(e["dup_h"] * e["rate"] * 12)],
        ["**Прямой эффект (вариант А)**", f"**{num(e['diag_h'] + e['dup_h'])}**", f"**{rub(e['direct'])}**"],
        ["Сокращение потерь ресторанов от простоя (косвенный)", num(e["downtime_h"]), rub(e["indirect"])],
        ["**Полный эффект (вариант Б)**", "—", f"**{rub(e['total'])}**"]])
    rows = []
    cum_a = cum_b = 0.0
    for t in range(len(a["flows"])):
        cum_a += a["disc"][t]
        cum_b += b["disc"][t]
        rows.append([str(t), num(1 / (1 + v["discount_rate"]) ** t, 3), rub(a["flows"][t]), rub(cum_a),
                     rub(b["flows"][t]), rub(cum_b)])
    out["cashflow"] = table(["Год", "Коэффициент дисконтирования", "Поток А, ₽", "NPV А нарастающим итогом, ₽",
                             "Поток Б, ₽", "NPV Б нарастающим итогом, ₽"], rows)
    be_a, be_b = sens["break_even"]
    out["summary"] = table(["Показатель", "Вариант А (прямой эффект)", "Вариант Б (с косвенным)"], [
        ["Единовременные затраты, ₽", rub(d["total"]), rub(d["total"])],
        ["Годовой чистый эффект, ₽", rub(a["annual"]), rub(b["annual"])],
        [f"NPV за {horizon(v)}, ₽", rub(a["npv"]), rub(b["npv"])],
        ["Индекс доходности PI", num(a["pi"], 2), num(b["pi"], 2)],
        ["Срок окупаемости простой", years(a["payback"]), years(b["payback"])],
        ["Срок окупаемости дисконтированный", years(a["dpayback"]), years(b["dpayback"])],
        ["Точка безубыточности (NPV ≥ 0), ресторанов", be(be_a), be(be_b)]])
    out["sensitivity"] = table(["Ресторанов", "Устройств", "Затраты на разработку и внедрение, ₽",
                                "NPV А, ₽", "NPV Б, ₽"],
                               [[rub(n), rub(r["dev"]["devices"]), rub(r["dev"]["total"]), rub(r["a"]["npv"]),
                                 rub(r["b"]["npv"])] for n, r in sens["rows"]])
    out["conclusion"] = conclusion(v, res, sens)
    return out


def horizon(v):
    h = v["horizon_years"]
    return f"{h} {plural(h, ('год', 'года', 'лет'))}"


def be(n):
    return "более 10 000" if n is None else rub(n)


def conclusion(v, res, sens):
    a, b, d = res["a"], res["b"], res["dev"]
    be_a, be_b = sens["break_even"]
    word = "положителен" if b["npv"] >= 0 else "отрицателен"
    return (f"При примерных значениях данных предприятия ({rub(v['restaurants'])} ресторанов, "
            f"{rub(d['devices'])} устройств) единовременные затраты составляют {rub(d['total'])} ₽. "
            f"По прямому эффекту — экономии времени поддержки — NPV за {horizon(v)} равен {rub(a['npv'])} ₽; "
            f"с учётом сокращения потерь ресторанов от простоя NPV {word} и равен {rub(b['npv'])} ₽, "
            f"дисконтированный срок окупаемости — {years(b['dpayback'])}. NPV становится неотрицательным "
            f"при числе ресторанов не менее {be(be_a)} по прямому эффекту и не менее {be(be_b)} — по полному.")


def sensitivity(data):
    v = values(data)
    rows = [(n, compute(dict(v, restaurants=n))) for n in data["sensitivity_restaurants"]]
    return {"rows": rows, "break_even": (break_even(v, "a"), break_even(v, "b"))}


# ---------- запись в главу ----------

def render(text, blocks):
    """Заменить содержимое между маркерами; неизвестный id — ошибка, таблица без маркера — ошибка."""
    found = set()

    def repl(m):
        bid = m.group("id")
        if bid not in blocks:
            raise KeyError(f"в главе маркер econ:begin {bid}, а таблицы {bid} нет")
        found.add(bid)
        return m.group(1) + blocks[bid].rstrip("\n") + "\n" + m.group(4)

    out = BLOCK_RE.sub(repl, text)
    missing = sorted(set(blocks) - found)
    if missing:
        raise KeyError("нет маркеров для: " + ", ".join(missing))
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--inputs", type=Path, default=INPUTS)
    ap.add_argument("--chapter", type=Path, default=CHAPTER)
    ap.add_argument("--check", action="store_true", help="не писать; код 1, если таблицы в главе устарели")
    ap.add_argument("--print", dest="show", action="store_true", help="только итоги в stdout")
    args = ap.parse_args(argv)
    data = load_inputs(args.inputs)
    res = compute(values(data))
    sens = sensitivity(data)
    print(conclusion(values(data), res, sens))
    if args.show:
        return 0
    text = args.chapter.read_text(encoding="utf-8")
    new = render(text, tables(data, res, sens))
    if args.check:
        stale = new != text
        print("таблицы главы 4 " + ("устарели: запустите economics.py без --check" if stale else "актуальны"))
        return 1 if stale else 0
    if new != text:
        args.chapter.write_text(new, encoding="utf-8")
        print(f"записано: {args.chapter}")
    else:
        print("без изменений")
    return 0


if __name__ == "__main__":
    sys.exit(main())
