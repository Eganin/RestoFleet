"""Схемы пояснительной записки ВКР: docs/diploma/img/<id>.png (200 dpi, ширина до 16 см), реш. 627.

Холст, рамки, стрелки, проверка наложений подписей — tools/coursework/figures.py, элементы BPMN — tools/practice/figures.py;
оба импортируются как модули и не меняются (меняется только каталог вывода). Схемы ВКР:
  architecture-d — 2.2, состав системы в ВКР: агенты (Device Owner), брокер с mTLS, backend по пакетам, Timescale,
                   УЦ устройств, Desktop- и Android-консоль, симулятор 10 000;
  deploy-vps     — 2.2, развёртывание на VPS: firewall, compose-сеть, наружу только 443 и 8883, бэкап, CI по тегу;
  access-model   — 5.2, проверка доступа к API: роль → права → область ресторанов → подтверждение → аудит;
  mtls-trust     — 5.4, цепочка доверия (корневой УЦ, device-ca), выпуск сертификата по CSR, mTLS, DynSec, отзыв;
  profile-layers — 2.7, слои профиля параметров, ResolveDesired, тень и отчёт «применено X из Y»;
  bpmn-to-be     — 2.8, процесс «как будет» практики, дополненный Desktop-консолью, R-10 и подтверждением команд.
Рисунки, общие с курсовой и практикой (it-landscape, bpmn-as-is, incident-pipeline, topic-tree), берутся из их img/
без копий — build_thesis.py ищет картинки и там. Места, зависящие от фактической реализации ДМ1–ДМ13, сверяются
с кодом в ДМ19a (метка в тексте главы 2).

Запуск (matplotlib — из venv вне репозитория, см. tools/coursework/README.md):
  /tmp/rf-venv/bin/python -I tools/diploma/figures.py                 # все схемы
  /tmp/rf-venv/bin/python -I tools/diploma/figures.py deploy-vps      # выбранные
"""
import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "diploma"
PRACTICE = ROOT / "tools" / "practice" / "figures.py"
SHARED_IMG = (ROOT / "docs" / "practice" / "img", ROOT / "docs" / "coursework" / "img",
              ROOT / "docs" / "experiments" / "img")


def load_practice():
    sys.dont_write_bytecode = True       # без __pycache__ в чужих каталогах
    spec = importlib.util.spec_from_file_location("rf_practice_figures", PRACTICE)
    module = importlib.util.module_from_spec(spec)
    sys.modules[spec.name] = module
    spec.loader.exec_module(module)
    module.cw.OUT = SRC / "img"          # Canvas.save пишет в cw.OUT
    return module


pf = load_practice()
cw = pf.cw
Canvas, Bpmn = cw.Canvas, pf.Bpmn
INK, MUTED, F1, F2, NOTE, DASH = cw.INK, cw.MUTED, cw.F1, cw.F2, cw.NOTE, cw.DASH
OUT_F, OUT_L, IN_F, IN_L = cw.OUT_F, cw.OUT_L, cw.IN_F, cw.IN_L


def lines(c, x, y_top, items, *, size=6.6, step=0.43, color=INK):
    for k, s in enumerate(items):
        c.text(x, y_top - k * step, s, size=size, ha="left", va="top", color=color)


# ---------- 2.2 Состав системы в ВКР ----------

def architecture_d():
    c = Canvas(10.2)
    rest = c.frame(0.1, 2.7, 3.95, 7.4, "Ресторан", size=8)
    agents = [("Агент: кухня", "Device Owner,\nкиоск браузера"), ("Агент: зал", "приложение\nофицианта"),
              ("Агент: сборка", "приложение\nсборщика")]
    for k, (t, s) in enumerate(agents):
        c.box(0.35, 7.85 - k * 1.55, 3.45, 1.25, t, sub=s, fill=OUT_F, edge=OUT_L, weight="bold", size=7.2,
              sub_size=6.3, sub_color=INK)
    c.text(2.07, 3.2, "регистрация по QR-коду,\nключ в Android Keystore", size=6.3, color=MUTED, style="italic")
    tg = c.box(0.1, 0.15, 3.95, 1.75, "Цели проверок", sub="бэкенд компании, кухонная\nстанция, эталонная цель",
               fill=F2, weight="bold", size=7.2, sub_size=6.3, sub_color=INK)
    c.arrow([(2.07, rest.y), (2.07, tg.top)], ls=(0, (2, 1.5)), color=OUT_L, label="HTTPS-проверки", off=(0.1, 0),
            lha="left", lva="center", size=6.3, lbg=None)
    srv = c.frame(4.65, 0.15, 6.75, 9.95, "Сервер RestoFleet (docker compose)", size=8)
    mq = c.box(4.9, 7.75, 3.0, 1.45, "Mosquitto 2.1", sub="DynSec: роли устройства\nи ресторанов; mTLS",
               fill=F1, weight="bold", size=7.4, sub_size=6.3, sub_color=INK)
    ng = c.box(8.35, 7.75, 2.8, 1.45, "nginx", sub="HTTPS, 443", fill=F1, weight="bold", size=7.4, sub_size=6.3,
               sub_color=INK)
    be = c.box(4.9, 2.85, 6.25, 4.15, "", fill="white")
    c.text(be.cx, be.top - 0.3, "Backend (Ktor + Koin), пакеты domain", size=7.4, weight="bold")
    lines(c, 5.1, be.top - 0.65, [
        "реестр, провижининг: код, QR, сертификат",
        "приём телеметрии, проверок и событий",
        "тени и профили параметров, «X из Y»",
        "правила R-01…R-12, рабочие часы, тревоги",
        "агрегатор проверок, классификатор инцидентов",
        "команды: подтверждение опасных, групповые",
        "роли admin, support, observer; журнал аудита",
        "доступность, отчёты, экспорт CSV"])
    db = c.box(4.9, 0.45, 3.65, 1.65, "PostgreSQL 17", sub="+ TimescaleDB: гипертаблицы,\nагрегаты, хранение 30 сут",
               fill=F1, weight="bold", size=7.2, sub_size=6.2, sub_color=INK)
    ca = c.box(8.85, 0.45, 2.3, 1.65, "УЦ устройств", sub="подпись CSR,\nсрок 90 сут", fill=NOTE, weight="bold",
               size=7.2, sub_size=6.2, sub_color=INK)
    c.arrow([(rest.right, 8.47), (mq.x, 8.47)], label="MQTT 5, mTLS", color=OUT_L, size=6.3)
    c.arrow([(5.6, mq.y), (5.6, be.top)], head="<|-|>", hs=6)
    c.text(5.7, mq.y - 0.17, "$share/backend", size=6.1, ha="left")
    c.arrow([(7.65, be.top), (7.65, mq.y)], hs=6)
    c.text(7.55, be.top + 0.2, "$CONTROL", size=6.1, ha="right")
    c.arrow([(ng.cx, ng.y), (ng.cx, be.top)], hs=6)
    c.arrow([(db.cx, be.y), (db.cx, db.top)], head="<|-|>", hs=6)
    c.arrow([(ca.cx, be.y), (ca.cx, ca.top)], hs=6, label="CSR", off=(0.1, 0), lha="left", lva="center", size=6.1,
            lbg=None)
    dk = c.box(12.0, 7.6, 3.9, 1.6, "Desktop-консоль", sub="рабочее место поддержки:\n10 разделов", fill=IN_F,
               edge=IN_L, weight="bold", size=7.4, sub_size=6.3, sub_color=INK)
    an = c.box(12.0, 5.6, 3.9, 1.35, "Android-консоль", sub="просмотр, тревоги, команды", fill=IN_F, edge=IN_L,
               weight="bold", size=7.4, sub_size=6.3, sub_color=INK)
    sim = c.box(12.0, 2.85, 3.9, 1.6, "Симулятор", sub="до 10 000 виртуальных\nустройств, сценарии отказов",
                fill=F2, weight="bold", size=7.4, sub_size=6.3, sub_color=INK)
    c.arrow([(dk.x, 8.6), (ng.right, 8.6)], head="<|-|>", hs=6, label="REST + WebSocket", size=6.2, color=IN_L)
    c.arrow([(an.x, an.cy), (11.7, an.cy), (11.7, 8.1), (ng.right, 8.1)], head="<|-|>", hs=6, color=IN_L)
    c.arrow([(sim.x, sim.cy), (srv.right, sim.cy)], label="MQTT, REST", size=6.2)
    return c.save("architecture-d")


# ---------- 2.2 Развёртывание на VPS ----------

def deploy_vps():
    c = Canvas(9.0)
    ag = c.box(0.1, 6.6, 3.2, 1.3, "Агенты ресторанов", sub="сертификат устройства", fill=OUT_F, edge=OUT_L,
               weight="bold", size=7.2, sub_size=6.3, sub_color=INK)
    co = c.box(0.1, 4.4, 3.2, 1.3, "Консоли поддержки", sub="Desktop, Android", fill=IN_F, edge=IN_L,
               weight="bold", size=7.2, sub_size=6.3, sub_color=INK)
    adm = c.box(0.1, 2.2, 3.2, 1.3, "Администратор", sub="SSH по ключу", fill=F2, weight="bold", size=7.2,
                sub_size=6.3, sub_color=INK)
    vps = c.frame(4.3, 0.15, 11.6, 8.7, "VPS 4 vCPU / 8 ГБ, Linux + Docker", size=8)
    c.ax.plot([4.75, 4.75], [0.5, 8.2], color=IN_L, lw=2.2, zorder=3)
    c.text(4.95, 0.55, "firewall: наружу 443, 8883 и SSH", size=6.3, ha="left", va="bottom", color=IN_L)
    net = c.frame(5.2, 1.0, 10.45, 6.9, "сеть compose", size=7.2, ls=DASH, fill="none")
    ng = c.box(5.5, 4.4, 2.7, 1.3, "nginx :443", sub="TLS домена", fill=F1, weight="bold", size=7.2, sub_size=6.3,
               sub_color=INK)
    mq = c.box(5.5, 6.0, 2.7, 1.25, "Mosquitto :8883", sub="только mTLS", fill=F1, weight="bold", size=7.2,
               sub_size=6.3, sub_color=INK)
    be = c.box(9.0, 4.4, 2.9, 1.3, "backend", sub="REST, WS, приём MQTT", fill=F1, weight="bold", size=7.2,
               sub_size=6.3, sub_color=INK)
    c.text(9.0 + 1.45, 6.95, "листенер с паролем —\nтолько внутри сети", size=6.2, color=MUTED, style="italic")
    pg = c.box(9.0, 1.4, 2.9, 1.5, "PostgreSQL +\nTimescaleDB", fill=F1, weight="bold", size=7.2)
    bk = c.box(12.45, 1.4, 3.05, 1.5, "бэкап", sub="pg_dump ежедневно,\nпроверка восстановления", fill=NOTE,
               weight="bold", size=7.2, sub_size=6.2, sub_color=INK)
    env = c.box(12.6, 4.4, 2.8, 1.3, ".env вне git", sub="пароли, ключ УЦ,\nсекрет JWT", fill=NOTE,
                weight="bold", size=7.2, sub_size=6.2, sub_color=INK)
    c.arrow([ag.r(), (3.9, ag.cy), (3.9, mq.cy), (mq.x, mq.cy)], color=OUT_L, label="8883", seg=0, size=6.3)
    c.arrow([co.r(), (ng.x, co.cy)], color=IN_L, label="443", at=0.25, size=6.3)
    c.arrow([adm.r(), (5.2, adm.cy)], label="22", at=0.3, size=6.3)
    c.arrow([ng.r(), be.l()], hs=6)
    c.arrow([(mq.right, mq.cy), (be.cx, mq.cy), (be.cx, be.top)], head="<|-|>", hs=6)
    c.arrow([(be.cx, be.y), (be.cx, pg.top)], head="<|-|>", hs=6)
    c.arrow([bk.l(), pg.r()], hs=6)
    c.arrow([(env.x, env.cy), (be.right, be.cy)], ls=(0, (2, 1.5)), hs=6)
    c.text(5.4, 2.15, "без seed:\nрестораны заводятся\nв Desktop-консоли", size=6.3, ha="left", color=MUTED,
           style="italic")
    ci = c.box(0.1, 0.2, 3.2, 1.3, "CI по тегу", sub="образы → деплой по SSH", fill=F2, weight="bold", size=7.2,
               sub_size=6.3, sub_color=INK)
    c.arrow([(ci.right, ci.cy), (4.3, ci.cy)], ls=(0, (2, 1.5)), hs=6)
    return c.save("deploy-vps")


# ---------- 2.6 Модель доступа ----------

def access_model():
    c = Canvas(7.6)
    y1, y2, h = 5.4, 2.0, 1.35
    r1 = [("Запрос консоли", "JWT в заголовке"), ("Аутентификация", "токен, пользователь,\nроль"),
          ("Право роли?", "AccessPolicy:\nроль → права"), ("Область", "observer — свои рестораны;\nчужой объект → 404, не 403")]
    xs = [0.1, 4.1, 8.1, 12.1]
    boxes = []
    for x, (t, s) in zip(xs, r1):
        boxes.append(c.box(x, y1, 3.6, h, t, sub=s, fill=F1, weight="bold", size=7.3, sub_size=6.3, sub_color=INK))
    for a, b in zip(boxes, boxes[1:]):
        c.arrow([a.r(), b.l()], hs=6)
    c.arrow([(boxes[1].cx, boxes[1].y), (boxes[1].cx, y1 - 0.75)], hs=6, color=IN_L)
    c.text(boxes[1].cx + 0.1, y1 - 0.45, "401", size=6.6, ha="left", color=IN_L, weight="bold")
    c.arrow([(boxes[2].cx, boxes[2].y), (boxes[2].cx, y1 - 0.75)], hs=6, color=IN_L)
    c.text(boxes[2].cx + 0.1, y1 - 0.45, "403", size=6.6, ha="left", color=IN_L, weight="bold")
    r2 = [("Опасная команда?", "reboot, install_update,\nlock_task, unlock_task"),
          ("428 + токен", "128 бит, 120 с, одноразовый,\nпривязан к цели и параметрам"),
          ("Повтор с X-RF-Confirm", "токен погашен →\nкоманда отправлена"),
          ("Журнал аудита", "в той же транзакции,\nчто изменение")]
    row2 = []
    for x, (t, s) in zip(xs, r2):
        fill = NOTE if t == "Журнал аудита" else "white"
        row2.append(c.box(x, y2, 3.6, h, t, sub=s, fill=fill, weight="bold", size=7.3, sub_size=6.2,
                          sub_color=INK))
    c.arrow([(boxes[3].cx, boxes[3].y), (boxes[3].cx, y1 - 0.85), (row2[0].cx, y1 - 0.85), (row2[0].cx, row2[0].top)],
            hs=6, label="доступ есть", seg=1, size=6.3)
    for a, b in zip(row2, row2[1:]):
        c.arrow([a.r(), b.l()], hs=6)
    c.arrow([(row2[0].cx, row2[0].y), (row2[0].cx, 0.85), (row2[3].cx, 0.85), (row2[3].cx, row2[3].y)], hs=6,
            label="обычное действие — сразу", seg=1, size=6.3)
    return c.save("access-model")


# ---------- 2.7 Слои профиля ----------

def profile_layers():
    c = Canvas(7.6)
    layers = [("Глобальный", "умолчания для всех"), ("Роль", "кухня, зал, сборка"),
              ("Ресторан", "уточнения ресторана"), ("Устройство", "индивидуальный diff")]
    x, w, h = 0.1, 3.6, 1.2
    boxes = []
    for k, (t, s) in enumerate(layers):
        boxes.append(c.box(x + k * 0.25, 5.9 - k * 1.5, w, h, t, sub=s, fill=F1 if k % 2 == 0 else F2,
                           weight="bold", size=7.3, sub_size=6.3, sub_color=INK))
    for a, b in zip(boxes, boxes[1:]):
        c.text(b.cx + 0.2, (a.y + b.top) / 2, "⊕", size=10, weight="bold")
    rd = c.box(5.0, 3.2, 4.4, 2.6, "", fill=NOTE)
    c.text(rd.cx, rd.top - 0.3, "DesiredResolver", size=7.6, weight="bold")
    lines(c, rd.x + 0.2, rd.top - 0.65, ["объекты сливаются рекурсивно;", "скаляры и списки заменяются",
                                         "целиком; явный null удаляет", "ключ; + часы и пояс ресторана;",
                                         "серверные ключи не публикуются"],
          size=6.2, step=0.36)
    for b in boxes:
        c.arrow([b.r(), (4.7, b.cy)], head="-", lw=0.7)
    c.ax.plot([4.7, 4.7], [boxes[-1].cy, boxes[0].cy], color=INK, lw=0.7, zorder=3)
    c.arrow([(4.7, rd.cy), rd.l()], hs=6)
    ds = c.box(10.0, 5.2, 2.6, 1.2, "desired v", sub="retained, MQTT", fill=IN_F, edge=IN_L, weight="bold",
               size=7.3, sub_size=6.3, sub_color=INK)
    ag = c.box(13.3, 5.2, 2.6, 1.2, "Агент", sub="валидация,\nприменение", fill=OUT_F, edge=OUT_L, weight="bold",
               size=7.3, sub_size=6.3, sub_color=INK)
    rp = c.box(13.3, 2.6, 2.6, 1.2, "reported v", sub="ошибки — в errors", fill=OUT_F, edge=OUT_L, weight="bold",
               size=7.3, sub_size=6.3, sub_color=INK)
    dl = c.box(10.0, 2.6, 2.6, 1.2, "delta", sub="desired − reported", fill=F1, weight="bold", size=7.3,
               sub_size=6.3, sub_color=INK)
    c.arrow([(rd.right, rd.cy), (9.7, rd.cy), (9.7, ds.cy), ds.l()], hs=6)
    c.arrow([ds.r(), ag.l()], hs=6, color=IN_L)
    c.arrow([(ag.cx, ag.y), (rp.cx, rp.top)], hs=6, color=OUT_L)
    c.arrow([rp.l(), dl.r()], hs=6)
    xy = c.box(9.4, 0.2, 6.5, 1.5, "Отчёт «применено X из Y»",
               sub="X — устройства с appliedVersion = version\nи пустой delta; R-12 — не применено > 10 мин",
               fill=F2, weight="bold", size=7.3, sub_size=6.3, sub_color=INK)
    c.arrow([(dl.cx, dl.y), (dl.cx, xy.top)], hs=6)
    return c.save("profile-layers")


# ---------- 2.8 BPMN «как будет» (практика + ВКР) ----------

def bpmn_to_be():
    c = Canvas(9.9)
    p = Bpmn(c)
    la, lv, le = "RestoFleet:\nагенты", "RestoFleet:\nсервер", "Инженер\nподдержки"
    pool_top = 9.8
    lanes = p.pool(0.1, pool_top, 15.8, [(la, 1.85), (lv, 2.9), (le, 3.3)],
                   title="Инцидент доступности: как будет")
    (a0, a1), (v0, v1), (e0, e1) = lanes[la], lanes[lv], lanes[le]
    ay = (a0 + a1) / 2
    vy1, vy2 = v1 - 0.8, v0 + 0.75
    ey1, ey2 = e1 - 1.05, e0 + 0.75
    fill = OUT_F
    st = p.event(2.1, ay, "timer-start")
    c.text(2.1, ay - 0.3, "интервал\nпроверки", size=6.0, va="top")
    a_1 = p.task(2.65, ay, 2.3, "Проверить цели\napi, kds, ref", fill=fill)
    a_2 = p.task(a_1.right + 0.4, ay, 2.65, "K = 3 неудачи →\nprobe_state down;\nобрыв связи → LWT", fill=fill)
    p.flow([st.r(), a_1.l()])
    p.flow([a_1.r(), a_2.l()])
    p.note(a_2.right + 0.5, ay - 0.5, 6.5, 1.0, "Время ответа каждой проверки → R-10\n(деградация: p95 > 2 с за 5 мин)")
    s_1 = p.task(a_2.x, vy1, 2.65, "Агрегировать\nпо ресторану и цели\n(окно 2 мин)", fill=fill)
    p.flow([a_2.b(), s_1.t()], label="MQTT", off=(0.08, 0), lha="left", lva="center", lbg=None)
    s_2 = p.task(s_1.right + 0.4, vy1, 2.6, "Классифицировать:\nR-07…R-10\nили R-01", fill=fill)
    s_3 = p.task(s_2.right + 0.4, vy1, 2.65, "Открыть инцидент,\nподавить дочерние\nтревоги", fill=fill)
    s_4 = p.task(s_3.x, vy2, 2.65, "Закрыть, когда\nусловия нет\n2 тика подряд", fill=fill)
    end_s = p.event(s_4.right + 0.55, vy2, "end", "закрыт", lpos="below", size=6.2)
    p.flow([s_1.r(), s_2.l()])
    p.flow([s_2.r(), s_3.l()])
    p.flow([s_3.b(), s_4.t()])
    p.flow([s_4.r(), end_s.l()])
    e_1 = p.task(1.85, ey1, 2.8, "Desktop-консоль:\nкарточка, «Почему\nтак решили»")
    wsx = s_3.right + 1.25
    p.flow([s_3.r(), (wsx, s_3.cy), (wsx, e1 - 0.25), (e_1.cx, e1 - 0.25), e_1.t()])
    c.text(12.3, e1 - 0.3, "WebSocket", size=6.3, va="top")
    g = p.gateway(e_1.right + 0.6, ey1, None)
    c.text(g.cx - 0.1, ey1 - 0.55, "вид инцидента?", size=6.2, ha="right", va="top")
    e_2 = p.task(g.right + 0.95, ey1, 2.65, "Передать\nэксплуатации\nс доказательствами")
    e_3 = p.task(e_2.x, ey2, 2.65, "Ресторан, команда\nустройству (опасная —\nс подтверждением)", size=6.2)
    p.flow([e_1.r(), g.l()])
    p.flow([g.r(), e_2.l()], label="бэкенд", off=(0, 0.06))
    p.flow([g.b(), (g.cx, ey2), e_3.l()], label="сеть, устройство", seg=0, at=0.8, off=(-0.1, 0), lha="right", lva="center", size=6.0)
    end_3 = p.event(e_3.right + 0.5, ey2, "message-end")
    end_2 = p.event(e_2.right + 1.25, ey1, "message-end")
    p.flow([e_2.r(), end_2.l()])
    p.flow([e_3.r(), end_3.l()])
    p.note(end_2.right + 0.45, ey1 - 0.5, 15.85 - end_2.right - 0.5, 1.0, "Действия инженера —\n"
                                                                         "в журнале аудита")
    p.note(end_2.right + 0.45, ey2 - 0.55, 15.85 - end_2.right - 0.5, 1.1, "Одна запись вместо тревоги\n"
                                                                          "на каждое устройство;\nR-01, R-05 подавлены")
    bands_top = e0 - 0.45
    rest = p.band(0.1, bands_top - 0.7, end_3.cx + 0.3 - 0.1, 0.7, "Ресторан")
    ops = p.band(end_2.cx - 0.3, bands_top - 0.7, 15.9 - end_2.cx + 0.3, 0.7, "Эксплуатация серверной части")
    p.message([end_3.b(), (end_3.cx, rest.top)])
    p.message([end_2.b(), (end_2.cx, ops.top)])
    return c.save("bpmn-to-be")


# ---------- 2.2.2 Модель данных ВКР ----------

def er_model_d():
    from matplotlib.patches import Rectangle
    c = Canvas(13.6)
    RH, HH = 0.32, 0.44
    MONO = cw.MONO

    def table(x, top, w, name, rows, *, new=False):
        h = HH + RH * len(rows) + 0.08
        y = top - h
        c.ax.add_patch(Rectangle((x, y), w, h, fc="white", ec=INK, lw=0.8, zorder=2))
        c.ax.add_patch(Rectangle((x, top - HH), w, HH, fc=IN_F if new else cw.F3, ec=INK, lw=0.8, zorder=2))
        c.text(x + w / 2, top - HH / 2, name, size=7.0, weight="bold", family=MONO, z=4)
        for k, (field, fresh) in enumerate(rows):
            ry = top - HH - RH * (k + 0.5) - 0.04
            c.text(x + 0.12, ry, field, size=6.2, ha="left", z=4, color=IN_L if fresh else INK,
                   weight="bold" if fresh else "normal")
        return cw.Box(x, y, w, h)

    line = dict(head="-", lw=0.8, z=1)
    W = 3.6
    col = [0.1, 4.1, 8.1, 12.1]
    rest = table(col[0], 13.4, W, "restaurants", [("id, code (UK)", False), ("name, city, address", False),
                                                  ("timezone", False), ("work_hours jsonb", True)])
    users = table(col[0], 9.3, W, "users", [("id, login (UK)", False), ("password_hash", False),
                                            ("role: admin | support |", True), ("observer", True)])
    ur = table(col[0], 11.35, W, "user_restaurants", [("user_id, restaurant_id", False)], new=True)
    dev = table(col[1], 13.4, W, "devices", [("id, restaurant_id", False), ("role, name, status", False),
                                             ("mode: normal | DO", False), ("agent_version", False)])
    shad = table(col[1], 10.85, W, "shadows", [("desired, reported", False), ("desired_version", False),
                                               ("delta_since", True)])
    apps = table(col[1], 8.55, W, "device_apps", [("device_id, pkg", False), ("version_code (R-11)", False)],
                 new=True)
    cert = table(col[1], 6.85, W, "device_certificates", [("serial, device_id", False),
                                                          ("not_after, revoked_at", False)], new=True)
    prof = table(col[2], 13.4, W, "param_profiles", [("scope: global | restaurant", False),
                                                     ("| role | device; ref", False), ("document jsonb", False),
                                                     ("version, updated_by", False)], new=True)
    rule = table(col[2], 10.6, W, "alert_rules", [("rule_id, scope, ref", False), ("enabled, params jsonb", False),
                                                  ("duration_sec", False), ("work_hours_only, version", False)],
                 new=True)
    grp = table(col[2], 7.8, W, "group_commands", [("id, restaurant_id", False), ("type, params, roles[]", False),
                                                   ("created_by", False)], new=True)
    audit = table(col[3], 13.4, W, "audit_log", [("ts, user_id, login, role", False), ("action, object_type,", False),
                                                 ("object_id, summary", False), ("details jsonb", False)], new=True)
    conf = table(col[3], 10.6, W, "command_confirmations", [("token_hash, user_id", False),
                                                            ("target, payload_hash", False),
                                                            ("expires_at, used_at", False)], new=True)
    cmd = table(col[3], 7.8, W, "commands", [("cmd_id, device_id", False), ("type, status, params", False),
                                             ("group_id", True)])
    # связи
    y = rest.top - 0.75
    c.arrow([(rest.right, y), (dev.x, y)], **line)
    c.arrow([(1.9, rest.y), (1.9, ur.top)], **line)
    c.arrow([(1.9, ur.y), (1.9, users.top)], **line)
    c.arrow([(dev.cx, dev.y), (dev.cx, shad.top)], **line)
    c.arrow([(dev.x + 0.4, dev.y), (dev.x + 0.4, dev.y - 0.3), (dev.x - 0.2, dev.y - 0.3), (dev.x - 0.2, cert.cy),
             (cert.x, cert.cy)], **line)
    c.arrow([(dev.x - 0.2, apps.cy), (apps.x, apps.cy)], **line)
    c.arrow([(grp.right, grp.cy), (cmd.x, grp.cy)], **line)
    # Timescale
    ts = c.frame(col[1], 0.15, 11.6, 4.55, "TimescaleDB: временные ряды", size=7.4, fill=F1)
    hyp = c.box(col[1] + 0.3, 1.25, 4.6, 2.3, "Гипертаблицы", sub="telemetry, probe_results,\nevents, probe_agg_1m;\n"
                                                                 "хранение сырых — 30 сут",
                fill="white", weight="bold", size=7.0, sub_size=6.1, sub_color=INK)
    agg = c.box(col[3] - 1.0, 1.25, 4.6, 2.3, "Непрерывные агрегаты", sub="probe_1h, telemetry_1h;\n"
                                                                         "хранение — 1 год",
                fill="white", weight="bold", size=7.0, sub_size=6.1, sub_color=INK)
    c.arrow([hyp.r(), agg.l()], hs=6, label="политика\nобновления", size=6.0, lbg=F1)
    c.text(ts.cx, 0.6, "чанк — 1 сут; p95 в агрегатах — по гистограмме корзин времени ответа", size=6.1, color=MUTED)
    c.text(col[0] + 0.1, 3.9, "Обозначения:", size=6.6, ha="left", weight="bold")
    c.box(col[0] + 0.1, 3.05, 0.6, 0.35, fill=IN_F, r=0)
    c.text(col[0] + 0.85, 3.22, "новая таблица ВКР", size=6.4, ha="left")
    c.box(col[0] + 0.1, 2.45, 0.6, 0.35, fill=cw.F3, r=0)
    c.text(col[0] + 0.85, 2.62, "существующая таблица", size=6.4, ha="left")
    c.text(col[0] + 0.1, 2.0, "выделено — новое поле;\nсвязи через область\n(scope, ref) не показаны",
           size=6.3, ha="left", va="top", color=MUTED)
    c.text(col[0] + 0.1, 6.85, "Не изменились:\ndevice_credentials,\nprovisioning_tokens,\ndevice_sessions, alerts,\n"
                               "alert_conditions, incidents,\nprobe_states, refresh_tokens", size=6.2, ha="left",
           va="top", color=MUTED)
    return c.save("er-model-d")


# ---------- 2.3.1 Раскладка Desktop-консоли ----------

def desktop_layout():
    c = Canvas(9.6)
    win = c.frame(0.1, 0.9, 15.8, 8.6, None, lw=1.0, fill="white")
    c.box(0.1, 8.95, 15.8, 0.55, "RestoFleet — рабочее место поддержки", fill=F2, size=7.2, weight="bold", r=0)
    nav = c.box(0.1, 0.9, 2.9, 8.05, fill=F1, r=0)
    items = ["Обзор", "Инциденты", "Доступность", "Рестораны", "Устройства", "Тревоги", None, "Профили", "Правила",
             "Отчёты", "Аудит"]
    y = 8.55
    for it in items:
        if it is None:
            c.text(0.3, y + 0.05, "Управление", size=6.0, ha="left", color=MUTED, style="italic")
            y -= 0.45
            continue
        sel = it == "Устройства"
        c.box(0.25, y - 0.22, 2.6, 0.48, it, fill=OUT_F if sel else "white", edge=OUT_L if sel else F2, size=6.8,
              ha="left", weight="bold" if sel else "normal")
        y -= 0.62
    c.text(0.3, 1.15, "логин · роль", size=6.2, ha="left", color=MUTED)
    lst = c.frame(3.2, 1.1, 6.0, 7.65, None, fill="white")
    c.box(3.35, 8.05, 5.7, 0.5, "поиск · ресторан ▾ · роль ▾ · проблемы", fill=F1, size=6.4, r=0.05)
    c.text(3.35, 7.7, "Список (main)", size=6.8, ha="left", weight="bold")
    for k in range(9):
        yy = 7.15 - k * 0.6
        c.box(3.35, yy - 0.22, 5.7, 0.48, "", fill=IN_F if k == 2 else "white", edge=F2, r=0.03)
        c.text(3.5, yy + 0.02, ["устройство · ресторан", "проблема", "заряд · t", "статус"][0], size=6.2, ha="left",
               color=INK if k == 2 else MUTED)
        c.text(8.95, yy + 0.02, "онлайн" if k % 3 else "офлайн", size=6.2, ha="right", color=MUTED)
    det = c.frame(9.4, 1.1, 6.35, 7.65, None, fill="white")
    c.text(9.55, 8.45, "Карточка (details)", size=6.8, ha="left", weight="bold")
    tabs = ["Состояние", "Проверки", "События", "Тень", "Команды"]
    x = 9.55
    for k, t in enumerate(tabs):
        w = 0.26 + 0.115 * len(t)
        c.box(x, 7.65, w, 0.45, t, fill=OUT_F if k == 0 else F1, edge=OUT_L if k == 0 else F2, size=6.0, r=0.03)
        x += w + 0.08
    c.box(9.55, 5.2, 6.05, 2.25, "графики телеметрии,\nпроверки целей, режим (обычный / DO)", fill=F1, size=6.4,
          color=MUTED)
    c.box(9.55, 3.6, 6.05, 1.35, "тень: desired / reported / delta,\nисточник значения — слой профиля", fill=F1,
          size=6.4, color=MUTED)
    c.box(9.55, 2.4, 2.6, 0.75, "Сообщение", fill="white", size=6.6)
    dang = c.box(12.4, 2.4, 3.2, 0.75, "Перезагрузить…", fill=NOTE, edge=IN_L, size=6.6, weight="bold")
    c.text(9.55, 1.75, "опасные команды — только admin, подтверждение\nвводом имени устройства", size=6.1,
           ha="left", va="center", color=IN_L)
    c.text(0.1, 0.45, "Секции «Профили», «Правила», «Аудит» и опасные действия скрыты по правам роли (GET /me). "
                      "Окно уже 1100 dp — одна панель.", size=6.3, ha="left", color=MUTED)
    c.arrow([(lst.right, 5.95), (det.x, 5.95)], hs=6, color=OUT_L)
    _ = (win, nav, dang)
    return c.save("desktop-layout")


# ---------- 5.4 Цепочка доверия и сертификат устройства ----------

def mtls_trust():
    c = Canvas(8.2)
    c.frame(0.1, 0.2, 5.4, 7.8, "Цепочка доверия", size=7.6)
    root = c.box(0.45, 5.6, 2.2, 1.35, "Корневой УЦ", sub="серверов;\nmake-ca.sh",
                 fill=NOTE, weight="bold", size=7.2, sub_size=6.3, sub_color=INK)
    srv = c.box(0.45, 3.1, 2.2, 1.7, "Серверные", sub="nginx, брокер;\nимя домена\nв SAN", fill=F1,
                weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    dca = c.box(2.95, 5.6, 2.2, 1.35, "device-ca", sub="свой корень;\nключ у backend", fill=NOTE,
                weight="bold", size=7.2, sub_size=6.3, sub_color=INK)
    dev = c.box(2.95, 3.1, 2.2, 1.7, "Устройство", sub="CN = deviceId,\nclientAuth,\n90 сут", fill=OUT_F,
                edge=OUT_L, weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    c.arrow([(srv.cx, root.y), (srv.cx, srv.top)], hs=6)
    c.arrow([(dca.cx, dca.y), (dca.cx, dev.top)], hs=6)
    lines(c, 0.45, 2.3, ["листенер mTLS брокера доверяет", "только device-ca: сертификат", "серверного корня не подходит"],
          size=6.2, step=0.36)
    c.frame(5.9, 0.2, 10.0, 7.8, "Выпуск, проверка и отзыв сертификата устройства", size=7.6)
    ag = c.box(6.2, 5.3, 2.9, 1.75, "Агент", sub="ключ EC P-256\nв AndroidKeyStore,\nне извлекается", fill=OUT_F,
               edge=OUT_L, weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    pr = c.box(9.6, 5.3, 2.9, 1.75, "POST /provision", sub="CSR → сертификат;\nпродление при\nостатке < 1/3 срока",
               fill="white", weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    be = c.box(13.0, 5.3, 2.7, 1.75, "Backend", sub="проверка CSR,\nCN := deviceId,\nучёт серийных №", fill=F1,
               weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    br = c.box(6.2, 1.9, 2.9, 1.9, "Брокер :8884", sub="mTLS: device-ca\n+ логин и пароль\nустройства", fill=F1,
               weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    ds = c.box(9.6, 1.9, 2.9, 1.9, "DynSec", sub="ACL роли device\nи роли ресторана\nrest-<id>", fill=F1,
               weight="bold", size=7.0, sub_size=6.2, sub_color=INK)
    rv = c.box(13.0, 1.9, 2.7, 1.9, "Отзыв", sub="disableClient\n+ revoked_at\nв базе", fill=NOTE, weight="bold",
               size=7.0, sub_size=6.2, sub_color=INK)
    c.arrow([ag.r(), pr.l()], head="<|-|>", hs=6)
    c.arrow([pr.r(), be.l()], head="<|-|>", hs=6)
    c.arrow([(ag.cx, ag.y), (br.cx, br.top)], hs=6, label="сертификат + пароль", size=6.2, lha="left",
            off=(0.1, 0))
    c.arrow([br.r(), ds.l()], hs=6, label="пароль", size=6.2)
    c.arrow([(be.cx, be.y), (rv.cx, rv.top)], hs=6, label="вывод\nустройства", size=6.2, lha="right", off=(-0.1, 0))
    c.arrow([rv.l(), ds.r()], hs=6)
    c.text(6.2, 0.75, "на VPS листенер с паролем (8883 брокера) — только внутри сети compose", size=6.2,
           ha="left", color=MUTED, style="italic")
    return c.save("mtls-trust")


FIGURES = {
    "mtls-trust": mtls_trust,
    "architecture-d": architecture_d,
    "deploy-vps": deploy_vps,
    "access-model": access_model,
    "profile-layers": profile_layers,
    "bpmn-to-be": bpmn_to_be,
    "er-model-d": er_model_d,
    "desktop-layout": desktop_layout,
}


def marker_ids():
    ids = []
    for path in sorted(SRC.glob("[0-9][0-9]-*.md")) + sorted(SRC.glob("appendix-*.md")):
        for line in path.read_text(encoding="utf-8").splitlines():
            if m := re.match(r"^\[\[FIG:\s*([^|\]]+?)\s*\|", line.strip()):
                ids.append(m.group(1))
    return ids


def shared(fig_id):
    return any((d / f"{fig_id}.png").exists() for d in SHARED_IMG)


def main(argv):
    wanted = argv or list(FIGURES)
    unknown = [w for w in wanted if w not in FIGURES]
    if unknown:
        print("нет такой схемы: " + ", ".join(unknown), file=sys.stderr)
        return 2
    for name in wanted:
        path = FIGURES[name]()
        print(f"  {path.relative_to(ROOT)}")
    ids = marker_ids()
    own = [i for i in ids if i in FIGURES]
    common = [i for i in ids if i not in FIGURES and shared(i)]
    missing = [i for i in ids if i not in FIGURES and not shared(i) and not (SRC / "img" / f"{i}.png").exists()]
    unused = [i for i in FIGURES if i not in ids]
    print(f"маркеров {len(ids)}: схем ВКР {len(own)}, общих с К и П {len(common)}, без картинки {len(missing)}")
    if missing:
        print("без картинки (снимки ДМ17 или рамка): " + ", ".join(missing))
    if unused:
        print("ВНИМАНИЕ: схемы без маркера в тексте: " + ", ".join(unused))
    for w in cw.WARNINGS:
        print("ВНИМАНИЕ: " + w)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
