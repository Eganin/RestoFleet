#!/usr/bin/env bash
# Деплой RestoFleet на VPS (ДМ13.3, разд. 4.6, реш. 601) — по тегу релиза образа бэкенда:
#
#   deploy/vps/deploy.sh <тег> [--no-pull] [--env-file <файл>]
#
# Шаги: предпроверки (место на диске, vps/.env, секреты vps/out/*, сертификаты) → pull образа → DynSec (идемпотентно)
# → migrate → up -d --wait → /health по HTTPS → dynsec-sync → smoke (/me под admin). Любой сбой — понятное сообщение
# и команда отката на прежний тег (он записан в vps/out/deployed-tag). Секреты не печатаются: пароль admin уходит в
# curl через stdin, токен — во временный файл 600.
# Переменные: RF_COMPOSE_EXTRA — дополнительные -f (локальный VPS-профиль), RF_CURL_CA — CA для проверки HTTPS
# (локально — CA стенда; на VPS не нужен: Let's Encrypt), RF_MIN_FREE_GB — минимум свободного места (5).
set -euo pipefail
cd "$(dirname "$0")/.."

log() { printf '== %s %s\n' "$(date '+%H:%M:%S')" "$*"; }
fail() {
  echo "FAIL: $*" >&2
  if [ -s vps/out/deployed-tag ]; then
    echo "Откат: deploy/vps/deploy.sh $(cat vps/out/deployed-tag)" >&2
  fi
  exit 1
}

tag=${1:-}
[ -n "$tag" ] || { echo "Использование: deploy/vps/deploy.sh <тег> [--no-pull] [--env-file <файл>]" >&2; exit 2; }
shift
pull=1
env_file=vps/.env
while [ $# -gt 0 ]; do
  case "$1" in
    --no-pull) pull=0 ;;
    --env-file) env_file=${2:?}; shift ;;
    *) echo "неизвестный параметр: $1" >&2; exit 2 ;;
  esac
  shift
done
[[ $tag =~ ^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$ ]] || fail "недопустимый тег: $tag"

# ---------- предпроверки ----------
command -v docker >/dev/null || fail "нет docker"
docker compose version >/dev/null 2>&1 || fail "нет docker compose v2"
command -v curl >/dev/null || fail "нет curl"
[ -f "$env_file" ] || fail "нет $env_file (образец — vps/.env.example)"
[ "$(stat -c '%a' "$env_file" 2>/dev/null || stat -f '%Lp' "$env_file")" = 600 ] || fail "$env_file должен быть 600"
env_get() { sed -n "s/^$1=//p" "$env_file" | tail -1; }
for var in RF_DOMAIN RF_BROKER_HOST RF_TLS_CERT RF_TLS_KEY DYNSEC_ADMIN_PASSWORD; do
  [ -n "$(env_get "$var")" ] || fail "в $env_file не задан $var"
done
domain=$(env_get RF_DOMAIN)
https_port=$(env_get RF_HTTPS_PORT)
https_port=${https_port:-443}
for f in "$(env_get RF_TLS_CERT)" "$(env_get RF_TLS_KEY)"; do
  [ -r "$f" ] || fail "нет файла TLS: $f (путь — от каталога deploy/ или абсолютный)"
done
for s in postgres-password jwt-secret admin-password support-password observer-password; do
  [ -s "vps/out/$s" ] || fail "нет секрета vps/out/$s (README, «Секреты»)"
done
[ -s certs/out/device-ca/device-ca.key ] || fail "нет CA устройств (deploy/certs/make-ca.sh)"
broker_certs=$(env_get RF_BROKER_CERTS)
broker_certs=${broker_certs:-./vps/out/broker}
[ -s "$broker_certs/server.crt" ] || fail "нет сертификата брокера $broker_certs (vps/make-broker-cert.sh <домен>)"
free_gb=$(df -Pk . | awk 'NR == 2 { print int($4 / 1048576) }')
[ "$free_gb" -ge "${RF_MIN_FREE_GB:-5}" ] || fail "свободно ${free_gb} ГБ, нужно ≥ ${RF_MIN_FREE_GB:-5}"

compose=(docker compose --env-file "$env_file" -f docker-compose.yml -f docker-compose.vps.yml)
if [ -n "${RF_COMPOSE_EXTRA:-}" ]; then
  read -r -a extra <<<"$RF_COMPOSE_EXTRA"
  compose+=("${extra[@]}")
fi
export RF_IMAGE_TAG=$tag
export RF_COMPOSE="${compose[*]}"
log "деплой тега $tag, домен $domain"

# ---------- образ ----------
if [ "$pull" = 1 ]; then
  "${compose[@]}" pull -q backend migrate || fail "образ бэкенда с тегом $tag не скачан"
fi

# ---------- DynSec и брокер ----------
"${compose[@]}" --profile init run --rm dynsec-init >/dev/null || fail "dynsec-init"
"${compose[@]}" up -d --wait mosquitto >/dev/null || fail "брокер не поднялся"
RF_ENV_FILE=$env_file vps/dynsec-prod.sh || fail "DynSec"
for s in backend-mqtt-password backend-sync-mqtt-password; do
  [ -s "vps/out/$s" ] || fail "нет vps/out/$s (vps/dynsec-prod.sh)"
done

# ---------- владельцы секретов (RV-6, реш. 768) ----------
# Compose без Swarm монтирует файлы секретов как есть (uid и права хоста). На Linux бэкенд (uid 10001, cap_drop ALL)
# не прочитал бы файлы 600 оператора, а «chmod 644» открыл бы их всем, включая ключ CA. Поэтому: секреты бэкенда —
# 10001:<группа оператора> 440 (оператор читает admin-password для smoke), пароль БД — 10001:70 440 (70 — postgres в
# образе TimescaleDB), ключ CA устройств — 10001:10001 400. chown делает одноразовый контейнер без сети (у оператора
# VPS есть docker, но не обязательно sudo). На macOS (Docker Desktop, локальный прогон) права bind-mount не действуют —
# шаг пропускается.
if [ "$(uname -s)" = Linux ]; then
  op_gid=$(id -g)
  docker run --rm --network none --user 0 --entrypoint /bin/sh \
    -v "$PWD/vps/out:/s" -v "$PWD/certs/out/device-ca:/ca" timescale/timescaledb:2.31.0-pg17 -c "
      set -e
      for f in backend-mqtt-password backend-sync-mqtt-password jwt-secret admin-password; do
        chown 10001:$op_gid /s/\$f && chmod 440 /s/\$f
      done
      chown 10001:70 /s/postgres-password && chmod 440 /s/postgres-password
      chown 10001:10001 /ca/device-ca.key && chmod 400 /ca/device-ca.key" \
    || fail "не удалось выставить владельцев секретов (vps/out, certs/out/device-ca)"
  [ "$(stat -c '%u:%a' certs/out/device-ca/device-ca.key)" = "10001:400" ] \
    || fail "ключ CA устройств должен быть 10001:400 (не chmod 644!)"
  log "владельцы секретов — ok"
fi

# ---------- миграции и стек ----------
"${compose[@]}" run --rm migrate >/dev/null || fail "миграции не применились"
# Первый администратор — по файлу vps/out/admin-password (идемпотентно: upsert, реш. 601, 612)
"${compose[@]}" --profile init run --rm admin-init >/dev/null || fail "admin не создан"
"${compose[@]}" up -d --wait --remove-orphans || fail "стек не поднялся (docker compose ps, logs backend)"

# ---------- проверки ----------
curl_tls=(-fsS --max-time 10)
[ -n "${RF_CURL_CA:-}" ] && curl_tls+=(--cacert "$RF_CURL_CA")
base="https://$domain:$https_port"
for _ in $(seq 1 30); do
  curl "${curl_tls[@]}" -o /dev/null "$base/health" 2>/dev/null && break
  sleep 2
done
curl "${curl_tls[@]}" -o /dev/null "$base/health" || fail "$base/health не отвечает"
log "/health — ok"

# dynsec-sync — сверка ролей ресторанов и учёток устройств (нужна после восстановления или переноса брокера; на новом
# сервере пуста). Своя учётка backend-sync (реш. 761). Ограничена по времени: без связи с брокером команда повторяет
# подключение бесконечно
sync_name="rf-dynsec-sync-$$"
"${compose[@]}" run --rm --no-deps --name "$sync_name" dynsec-sync >/dev/null 2>&1 &
sync_pid=$!
for _ in $(seq 1 "${RF_SYNC_TIMEOUT_SEC:-90}"); do
  kill -0 "$sync_pid" 2>/dev/null || break
  sleep 1
done
if kill -0 "$sync_pid" 2>/dev/null; then
  docker rm -f "$sync_name" >/dev/null 2>&1 || true
  wait "$sync_pid" 2>/dev/null || true
  echo "WARN: dynsec-sync не завершился за ${RF_SYNC_TIMEOUT_SEC:-90} с (брокер? docker compose logs mosquitto) — стек работает" >&2
elif wait "$sync_pid"; then
  log "dynsec-sync — ok"
else
  echo "WARN: dynsec-sync завершился с ошибкой — стек работает, сверку повторить вручную" >&2
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
chmod 700 "$tmp"
# Пароль admin — через stdin curl (не argv); ответ с токеном — в файл 600
python3 -I -c 'import json, sys; print(json.dumps({"login": "admin", "password": sys.stdin.read().strip()}))' \
  <vps/out/admin-password | curl "${curl_tls[@]}" -H 'Content-Type: application/json' --data-binary @- \
  -o "$tmp/token.json" "$base/api/v1/auth/login" || fail "вход admin не удался (первый администратор — README)"
python3 -I -c 'import json, sys; print("Authorization: Bearer " + json.load(open(sys.argv[1]))["accessToken"])' \
  "$tmp/token.json" >"$tmp/auth.header"
curl "${curl_tls[@]}" -H @"$tmp/auth.header" -o "$tmp/me.json" "$base/api/v1/me" || fail "/me не отвечает"
role=$(python3 -I -c 'import json, sys; print(json.load(open(sys.argv[1]))["role"])' "$tmp/me.json")
[ "$role" = admin ] || fail "/me вернул роль $role вместо admin"
log "smoke /me (admin) — ok"

printf '%s\n' "$tag" >vps/out/deployed-tag
log "готово: тег $tag развёрнут; откат — deploy/vps/deploy.sh <прежний тег>"
