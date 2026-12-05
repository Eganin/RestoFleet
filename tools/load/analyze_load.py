"""Обработка нагрузочного прогона 10 000 (ДМ13.2, реш. 604): только stdlib.

Читает каталог прогона logs/load/<сценарий>/ (его пишет tools/load/run-load.sh):
  summary.csv, commands.csv, timeline.csv — симулятор (FR-SM-07);
  docker-stats.csv — сэмплер tools/experiments/sample_docker_stats.py (CPU % одного ядра, байты памяти);
  db.csv — сэмплер БД run-load.sh: ts_ms, telemetry_rows, probe_rows, event_rows, lag_ms (now − max(ts) телеметрии);
  db-size.txt — `before <байт>` / `after <байт>`; broker-restart.txt — `restart_sec <с> clients <N>`;
  registration.csv — отчёт регистрации (необязательно); conditions.txt — условия.
Пишет metrics.json и печатает (или пишет --md) markdown-таблицу для docs/experiments/load-10k.md.
Экстраполяция на сутки — линейная по окну замера (оговорка в отчёте).

Запуск: python3 -I tools/load/analyze_load.py logs/load/load-10k [--md out.md]
"""
import argparse
import csv
import json
import math
from pathlib import Path

DAY_SEC = 86_400
MIB = 1024 * 1024
SERVICES = ["backend", "mosquitto", "postgres", "apk-host", "pg-backup", "simulator"]


def read_csv(path: Path) -> list:
    if not path.exists():
        return []
    with path.open(newline="") as handle:
        return list(csv.DictReader(handle))


def num(value, default=None):
    try:
        return float(value) if value not in (None, "") else default
    except ValueError:
        return default


def nearest_rank(values: list, percent: float):
    """Как в симуляторе (Percentiles.kt): значение — элемент выборки."""
    if not values:
        return None
    ordered = sorted(values)
    rank = min(max(math.ceil(percent / 100 * len(ordered)), 1), len(ordered))
    return ordered[rank - 1]


def read_pairs(path: Path) -> dict:
    """Файл строк `ключ значение` → словарь чисел."""
    result = {}
    if path.exists():
        for line in path.read_text().splitlines():
            parts = line.split()
            for key, value in zip(parts[0::2], parts[1::2]):
                parsed = num(value)
                if parsed is not None:
                    result[key] = parsed
    return result


def service_of(container: str):
    """`restofleet-vps-backend-1` → `backend`; `…-simulator-run-…` → `simulator`."""
    for service in SERVICES:
        if f"-{service}-" in container or container.endswith(f"-{service}"):
            return service
    return None


def resources(rows: list, window: tuple) -> dict:
    """CPU (среднее и максимум, % ядра) и память (максимум, МиБ) по сервисам внутри окна замера."""
    start, end = window
    by_service = {}
    for row in rows:
        ts = num(row.get("ts_ms"))
        service = service_of(row.get("name", ""))
        if service is None or ts is None or not (start <= ts <= end):
            continue
        entry = by_service.setdefault(service, {"cpu": [], "mem": [], "limit": 0.0})
        entry["cpu"].append(num(row.get("cpu_pct"), 0.0))
        entry["mem"].append(num(row.get("mem_used_bytes"), 0.0))
        entry["limit"] = max(entry["limit"], num(row.get("mem_limit_bytes"), 0.0))
    result = {}
    for service, entry in sorted(by_service.items()):
        result[service] = {
            "cpu_avg_pct": round(sum(entry["cpu"]) / len(entry["cpu"]), 1),
            "cpu_max_pct": round(max(entry["cpu"]), 1),
            "mem_max_mib": round(max(entry["mem"]) / MIB, 1),
            "mem_limit_mib": round(entry["limit"] / MIB, 1),
            "samples": len(entry["cpu"]),
        }
    return result


def db_rates(rows: list, window: tuple) -> dict:
    """Записано в БД за окно (строк/с) и задержка приёма (now − max(ts)): p50, p95, максимум."""
    start, end = window
    inside = [r for r in rows if num(r.get("ts_ms")) is not None and start <= num(r["ts_ms"]) <= end]
    if len(inside) < 2:
        return {}
    first, last = inside[0], inside[-1]
    span = (num(last["ts_ms"]) - num(first["ts_ms"])) / 1000
    rates = {}
    for key in ("telemetry_rows", "probe_rows", "event_rows"):
        delta = num(last.get(key), 0.0) - num(first.get(key), 0.0)
        rates[key.replace("_rows", "_per_sec")] = round(delta / span, 1) if span > 0 else None
    lags = [num(r.get("lag_ms")) for r in inside if num(r.get("lag_ms")) is not None]
    rates["written_per_sec"] = round(sum(v for v in rates.values() if v is not None), 1)
    rates["lag_p50_ms"] = nearest_rank(lags, 50)
    rates["lag_p95_ms"] = nearest_rank(lags, 95)
    rates["lag_max_ms"] = max(lags) if lags else None
    rates["span_sec"] = round(span, 1)
    return rates


def analyze(run_dir: Path) -> dict:
    summary = (read_csv(run_dir / "summary.csv") or [{}])[0]
    window = (num(summary.get("window_start_ms"), 0.0), num(summary.get("window_end_ms"), float("inf")))
    window_sec = num(summary.get("window_sec"), 0.0)
    devices = int(num(summary.get("devices"), 0))
    msgs_out = num(summary.get("msgs_out"), 0.0)
    commands = read_csv(run_dir / "commands.csv")
    latencies = [num(c.get("latency_ms")) for c in commands if num(c.get("latency_ms")) is not None]
    db = db_rates(read_csv(run_dir / "db.csv"), window)
    size = read_pairs(run_dir / "db-size.txt")
    broker = read_pairs(run_dir / "broker-restart.txt")
    registration = (read_csv(run_dir / "registration.csv") or [{}])[-1]
    in_rate = msgs_out / window_sec if window_sec else None
    growth = size.get("after", 0.0) - size.get("before", 0.0) if size else None
    metrics = {
        "scenario": summary.get("name"),
        "devices": devices,
        "window_sec": window_sec,
        "connected_at_window_start": int(num(summary.get("connected_at_window_start"), 0)),
        "connected_at_window_end": int(num(summary.get("connected_at_window_end"), 0)),
        "connect_failures": int(num(summary.get("connect_failures"), 0)),
        "connection_losses": int(num(summary.get("connection_losses"), 0)),
        "publish_errors": int(num(summary.get("publish_errors"), 0)),
        "msgs_in_per_sec": round(in_rate, 1) if in_rate is not None else None,
        "commands_sent": len(commands),
        "commands_answered": len(latencies),
        "command_p50_ms": nearest_rank(latencies, 50),
        "command_p95_ms": nearest_rank(latencies, 95),
        "db": db,
        "db_growth_mib": round(growth / MIB, 1) if growth is not None else None,
        "db_growth_per_day_mib": round(growth / MIB * DAY_SEC / window_sec, 1) if growth and window_sec else None,
        "msgs_per_day": round(in_rate * DAY_SEC) if in_rate else None,
        "broker_restart_sec": broker.get("restart_sec"),
        "broker_clients": int(broker["clients"]) if "clients" in broker else None,
        "registration_sec": round(num(registration.get("duration_ms"), 0.0) / 1000, 1) if registration else None,
        "registered": int(num(registration.get("registered"), 0)) if registration else None,
        "resources": resources(read_csv(run_dir / "docker-stats.csv"), window),
    }
    return metrics


def fmt(value, unit: str = "") -> str:
    if value is None:
        return "—"
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    text = f"{value:,}".replace(",", " ") if isinstance(value, int) else str(value)
    return f"{text} {unit}".strip()


def markdown(m: dict) -> str:
    db = m.get("db") or {}
    lines = [
        f"| Показатель | {m.get('scenario') or 'прогон'} |",
        "|---|---|",
        f"| Устройств (план) | {fmt(m['devices'])} |",
        f"| Окно замера | {fmt(m['window_sec'], 'с')} |",
        f"| Подключено в начале / в конце окна | {fmt(m['connected_at_window_start'])} / "
        f"{fmt(m['connected_at_window_end'])} |",
        f"| Ошибок подключения / обрывов / ошибок публикации | {fmt(m['connect_failures'])} / "
        f"{fmt(m['connection_losses'])} / {fmt(m['publish_errors'])} |",
        f"| Сообщений на входе брокера | {fmt(m['msgs_in_per_sec'], 'в с')} |",
        f"| Записано в БД (телеметрия + пробы + события) | {fmt(db.get('written_per_sec'), 'строк/с')} |",
        f"| Задержка приёма now − max(ts): p50 / p95 / макс. | {fmt(db.get('lag_p50_ms'), 'мс')} / "
        f"{fmt(db.get('lag_p95_ms'), 'мс')} / {fmt(db.get('lag_max_ms'), 'мс')} |",
        f"| Команды-выборка: отправлено / ответ | {fmt(m['commands_sent'])} / {fmt(m['commands_answered'])} |",
        f"| Доставка команды p50 / p95 | {fmt(m['command_p50_ms'], 'мс')} / {fmt(m['command_p95_ms'], 'мс')} |",
        f"| Рост БД за окно / экстраполяция на сутки | {fmt(m['db_growth_mib'], 'МиБ')} / "
        f"{fmt(m['db_growth_per_day_mib'], 'МиБ')} |",
        f"| Сообщений в сутки (экстраполяция) | {fmt(m['msgs_per_day'])} |",
        f"| Регистрация (провижининг + клиенты DynSec) | {fmt(m['registered'])} за {fmt(m['registration_sec'], 'с')} |",
        f"| Перезапуск брокера с клиентами DynSec | {fmt(m['broker_restart_sec'], 'с')} "
        f"({fmt(m['broker_clients'])} клиентов) |",
    ]
    if m.get("resources"):
        lines += ["", "| Сервис | CPU сред. / макс., % ядра | ОЗУ макс. / лимит, МиБ |", "|---|---|---|"]
        for service, r in m["resources"].items():
            lines.append(
                f"| {service} | {fmt(r['cpu_avg_pct'])} / {fmt(r['cpu_max_pct'])} | "
                f"{fmt(r['mem_max_mib'])} / {fmt(r['mem_limit_mib'])} |"
            )
    return "\n".join(lines) + "\n"


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("run_dir", type=Path)
    parser.add_argument("--md", type=Path)
    args = parser.parse_args(argv)
    metrics = analyze(args.run_dir)
    (args.run_dir / "metrics.json").write_text(json.dumps(metrics, ensure_ascii=False, indent=2) + "\n")
    text = markdown(metrics)
    if args.md:
        args.md.write_text(text)
    else:
        print(text, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
