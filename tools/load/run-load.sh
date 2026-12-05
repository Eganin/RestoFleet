#!/usr/bin/env bash
# Нагрузка 10 000 устройств на VPS-подобном профиле (ДМ13.2, FR-SM-08, реш. 604): стек поднимает
# deploy/vps/local-vps.sh up --with-test-tools (лимиты ≤ 4 CPU / 5 ГБ), симулятор — в той же сети compose.
#
#   tools/load/run-load.sh register <N>        # дорегистрировать до N устройств (tokens:batch → /provision, 16
#                                              # параллельно; кэш учёток deploy/out/sim/creds.jsonl, 600)
#   tools/load/run-load.sh broker-restart      # время перезапуска брокера с клиентами DynSec (до healthy)
#   tools/load/run-load.sh run <сценарий>      # tools/load/scenarios/<сценарий>.yaml: сэмплеры docker stats и БД,
#                                              # прогон симулятора, размер БД, analyze_load.py → logs/load/<сценарий>/
#
# Лимит провижининга поднимается переменной RF_RATELIMIT_PROVISIONPERMINUTE только на время регистрации (V-12, реш.
# 604) и возвращается в trap. Секреты не печатаются: пароль admin симулятор читает из compose-секрета.
set -euo pipefail
cd "$(dirname "$0")/../.."

vps() { deploy/vps/local-vps.sh compose "$@"; }
log() { printf '== %s %s\n' "$(date '+%H:%M:%S')" "$*"; }
psql_q() { vps exec -T postgres psql -qAt -U restofleet -d restofleet -c "$1"; }

backend_with_limit() {
  log "backend: RF_RATELIMIT_PROVISIONPERMINUTE=$1"
  RF_RATELIMIT_PROVISIONPERMINUTE=$1 vps up -d --wait --no-deps backend >/dev/null
}

prepare_dirs() {
  umask 077
  mkdir -p deploy/out/sim logs/experiments logs/load
  chmod 700 deploy/out/sim
}

conditions() {
  echo "date: $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
  echo "git: $(git rev-parse --short HEAD)$(git diff --quiet || echo '+dirty')"
  echo "host: $(sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m), cpus $(sysctl -n hw.ncpu 2>/dev/null)"
  echo "docker: $(docker info --format '{{.ServerVersion}}, VM cpus {{.NCPU}}, mem {{.MemTotal}}')"
  echo "profile: VPS-like local (deploy/vps/local-vps.sh), limits from deploy/vps/out/local.env"
  echo "simulator: cpus ${RF_SIM_CPUS:-2}, mem ${RF_SIM_MEM:-2g}, heap ${RF_SIM_HEAP:-1500m}"
}

db_sampler() { # db_sampler <файл> — каждые 10 с: строки телеметрии, проб, событий и задержка приёма
  echo "ts_ms,telemetry_rows,probe_rows,event_rows,lag_ms" >"$1"
  while true; do
    psql_q "SELECT (extract(epoch FROM clock_timestamp()) * 1000)::bigint, (SELECT count(*) FROM telemetry),
      (SELECT count(*) FROM probe_results), (SELECT count(*) FROM events),
      (SELECT (extract(epoch FROM clock_timestamp() - max(ts)) * 1000)::bigint FROM telemetry)" 2>/dev/null \
      | tr '|' ',' >>"$1" || true
    sleep 10
  done
}

broker_restart() { # печатает `restart_sec <с> clients <N>`
  local clients start end
  clients=$(psql_q "SELECT count(*) FROM devices WHERE status <> 'decommissioned'" 2>/dev/null \
    || psql_q "SELECT count(*) FROM devices")
  start=$(python3 -I -c 'import time; print(time.time())')
  vps restart mosquitto >/dev/null
  vps up -d --wait mosquitto >/dev/null
  end=$(python3 -I -c 'import time; print(time.time())')
  printf 'restart_sec %.1f clients %s\n' "$(python3 -I -c "print($end - $start)")" "$clients"
}

cmd=${1:-}
case "$cmd" in
  register)
    count=${2:?нужно число устройств}
    prepare_dirs
    backend_with_limit 100000
    trap 'backend_with_limit 60' EXIT
    log "register: до $count устройств, параллельно ${PARALLEL:-16}"
    vps --profile test-tools run --rm --no-deps -T simulator \
      register --scenario /load-scenarios/load-10k.yaml --devices "$count" --parallel "${PARALLEL:-16}" \
      --results /results 2>&1 | tee -a logs/load/registration.log
    ;;
  broker-restart)
    broker_restart
    ;;
  run)
    name=${2:?нужно имя сценария}
    [[ $name =~ ^[A-Za-z0-9][A-Za-z0-9._-]*$ && $name != *..* ]] || { echo "недопустимое имя: $name" >&2; exit 2; }
    [ -f "tools/load/scenarios/$name.yaml" ] || { echo "нет tools/load/scenarios/$name.yaml" >&2; exit 2; }
    prepare_dirs
    out="logs/load/$name"
    rm -rf "$out" "logs/experiments/$name"
    mkdir -p "$out"
    conditions >"$out/conditions.txt"
    cp logs/experiments/registration.csv "$out/registration.csv" 2>/dev/null || true
    echo "before $(psql_q "SELECT pg_database_size('restofleet')")" >"$out/db-size.txt"
    python3 -I tools/experiments/sample_docker_stats.py "$out/docker-stats.csv" --interval 5 \
      --prefix restofleet-vps- &
    stats_pid=$!
    db_sampler "$out/db.csv" &
    db_pid=$!
    trap 'kill "$stats_pid" "$db_pid" 2>/dev/null || true' EXIT
    log "run: $name"
    vps --profile test-tools run --rm --no-deps -T simulator \
      experiment --scenario "/load-scenarios/$name.yaml" --results /results 2>&1 | tee "$out/simulator.log"
    kill "$stats_pid" "$db_pid" 2>/dev/null || true
    wait "$stats_pid" 2>/dev/null || true
    echo "after $(psql_q "SELECT pg_database_size('restofleet')")" >>"$out/db-size.txt"
    cp logs/experiments/"$name"/*.csv "$out/" 2>/dev/null || true
    broker_restart >"$out/broker-restart.txt"
    python3 -I tools/load/analyze_load.py "$out"
    ;;
  *)
    echo "Использование: tools/load/run-load.sh register <N> | broker-restart | run <сценарий>" >&2
    exit 2
    ;;
esac
