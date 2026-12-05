#!/usr/bin/env bash
# VPS-подобный профиль локально (ДМ13.3, реш. 601, 626): тот же путь, что на VPS (deploy.sh), но домен localhost,
# сертификат и CA стенда, порты 8443 (HTTPS) и 8883 (→ mTLS 8884), лимиты ≤ 4 CPU / 5 ГБ, без seed. Проект compose
# `restofleet-vps`: стенд разработки (`restofleet`) и его тома не затрагиваются, но порты 8443/8883 у них общие —
# поднимать что-то одно.
#
#   deploy/vps/local-vps.sh up [--with-test-tools]   # подготовка, сборка образов, deploy.sh, (toxiproxy, simulator)
#   deploy/vps/local-vps.sh status                   # docker compose ps
#   deploy/vps/local-vps.sh down [--purge]           # остановить (с --purge — удалить и тома проекта)
#   deploy/vps/local-vps.sh compose <аргументы…>     # docker compose этого профиля (exec, logs, run …)
#   deploy/vps/local-vps.sh test backend|security    # test-backend.sh / test-security.sh против этого профиля
#
# Секреты — vps/out/* (600, вне git); пароль admin — vps/out/admin-password. Ничего секретного не печатается.
set -euo pipefail
cd "$(dirname "$0")/.."

log() { printf '== %s %s\n' "$(date '+%H:%M:%S')" "$*"; }
fail() { echo "FAIL: $*" >&2; exit 1; }

export COMPOSE_PROJECT_NAME=restofleet-vps
env_file=vps/out/local.env
compose=(docker compose --env-file "$env_file" -f docker-compose.yml -f docker-compose.vps.yml
  -f vps/docker-compose.vps-local.yml)

secret() { # secret <имя> <байт>: vps/out/<имя>, если нет
  local file="vps/out/$1"
  [ -s "$file" ] && return
  openssl rand -base64 "$2" | tr -d '\n/+=' >"$file"
  printf '\n' >>"$file"
  chmod 600 "$file"
}

prepare() {
  command -v openssl >/dev/null || fail "нужен openssl"
  docker info >/dev/null 2>&1 || fail "Docker не запущен"
  umask 077
  mkdir -p vps/out vps/out/backups out/sim
  chmod 700 vps/out out
  if [ ! -s certs/out/server.crt ] || [ ! -s certs/out/device-ca/device-ca.crt ]; then
    ./certs/make-ca.sh >/dev/null
    log "CA стенда и CA устройств выпущены (deploy/certs/out)"
  fi
  for s in postgres-password:32 jwt-secret:48 admin-password:24 support-password:24 observer-password:24; do
    secret "${s%%:*}" "${s##*:}"
  done
  if [ ! -s "$env_file" ]; then
    local dynsec
    dynsec=$(openssl rand -base64 32 | tr -d '/+=\n')
    {
      echo "RF_DOMAIN=localhost"
      echo "RF_BROKER_HOST=10.0.2.2"
      echo "RF_HTTPS_PORT=8443"
      echo "RF_MQTT_PORT=8883"
      echo "RF_TLS_CERT=./certs/out/broker/server.crt"
      echo "RF_TLS_KEY=./certs/out/broker/server.key"
      echo "RF_BROKER_CERTS=./certs/out/broker"
      echo "DYNSEC_ADMIN_PASSWORD=$dynsec"
      echo "RF_BACKEND_IMAGE=restofleet/backend"
      echo "RF_IMAGE_TAG=vps-local"
      echo "TZ=Europe/Moscow"
      echo "RF_BACKUP_DIR=./vps/out/backups"
      # Лимиты локального прогона: ≤ 4 CPU / 5 ГБ (реш. 601)
      echo "RF_LIM_BROKER_CPUS=0.75"
      echo "RF_LIM_BROKER_MEM=768M"
      echo "RF_LIM_NGINX_CPUS=0.25"
      echo "RF_LIM_NGINX_MEM=128M"
      echo "RF_LIM_DB_CPUS=1.25"
      echo "RF_LIM_DB_MEM=2048M"
      echo "RF_LIM_BACKEND_CPUS=1.5"
      echo "RF_LIM_BACKEND_MEM=1792M"
      echo "RF_LIM_BACKUP_CPUS=0.25"
      echo "RF_LIM_BACKUP_MEM=256M"
    } >"$env_file"
    unset dynsec
    chmod 600 "$env_file"
    log "vps/out/local.env создан"
  fi
  # Образ профиля — :vps-local и для команд вне deploy.sh (run-load.sh, compose …): не :dev стенда разработки
  grep -q '^RF_IMAGE_TAG=' "$env_file" || echo "RF_IMAGE_TAG=vps-local" >>"$env_file"
}

build_images() {
  (cd .. && ./gradlew -q :server:app:installDist)
  docker build -q -t restofleet/backend:vps-local ../server/app >/dev/null
  log "образ restofleet/backend:vps-local собран"
  if [ "$1" = 1 ]; then
    (cd .. && ./gradlew -q :server:simulator:installDist)
    docker build -q -t restofleet/simulator:vps-local ../server/simulator >/dev/null
    log "образ restofleet/simulator:vps-local собран"
  fi
}

cmd=${1:-}
case "$cmd" in
  up)
    tools=0
    [ "${2:-}" = "--with-test-tools" ] && tools=1
    prepare
    build_images "$tools"
    RF_COMPOSE_EXTRA="-f vps/docker-compose.vps-local.yml" RF_CURL_CA=certs/out/public/ca.crt \
      vps/deploy.sh vps-local --no-pull --env-file "$env_file"
    if [ "$tools" = 1 ]; then
      "${compose[@]}" --profile test-tools up -d --wait toxiproxy >/dev/null
      log "инструменты проверок: toxiproxy; симулятор — local-vps.sh compose --profile test-tools run --rm simulator …"
    fi
    "${compose[@]}" ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
    ;;
  status)
    "${compose[@]}" ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
    ;;
  down)
    if [ "${2:-}" = "--purge" ]; then
      "${compose[@]}" --profile test-tools --profile init down -v --remove-orphans
    else
      "${compose[@]}" --profile test-tools --profile init down --remove-orphans
    fi
    ;;
  compose)
    shift
    "${compose[@]}" "$@"
    ;;
  test)
    # Проверки стенда против этого профиля (V-3, реш. 799): compose и пароли VPS-профиля, mTLS снаружи — 8883
    case "${2:-}" in
      backend | security) ;;
      *) fail "local-vps.sh test backend|security" ;;
    esac
    RF_COMPOSE="${compose[*]}" RF_SECRETS_DIR=vps/out RF_MTLS_PORT=8883 RF_BASE_URL=https://localhost:8443 \
      ./"test-$2.sh"
    ;;
  *)
    echo "Использование: deploy/vps/local-vps.sh up [--with-test-tools] | status | down [--purge] | compose <…> |" \
      "test backend|security" >&2
    exit 2
    ;;
esac
