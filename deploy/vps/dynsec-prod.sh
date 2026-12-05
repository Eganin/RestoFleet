#!/usr/bin/env bash
# DynSec VPS (ДМ13.3): роли продукта `device` и `backend-service` (общий deploy/mosquitto/dynsec-roles.sh) и учётка
# `backend` — без dev-клиентов и роли operator-dev стенда. Идемпотентно; пароль `backend` создаётся один раз и пишется
# только в vps/out/backend-mqtt-password (600). Роли ресторанов `rest-<id>` создаёт бэкенд (провижининг, dynsec-sync).
# Пароль admin DynSec — из vps/.env (DYNSEC_ADMIN_PASSWORD), уходит в контейнер только через stdin.
#
#   deploy/vps/dynsec-prod.sh            (из любого каталога; брокер VPS-стека должен работать)
# RF_COMPOSE — команда compose стека (по умолчанию как в deploy.sh).
set -euo pipefail
cd "$(dirname "$0")/.."
. mosquitto/broker-opts.sh
fail() { echo "FAIL: $*" >&2; exit 1; }

env_file=${RF_ENV_FILE:-vps/.env}
[ -f "$env_file" ] || fail "нет $env_file"
DYNSEC_ADMIN_PASSWORD=$(sed -n 's/^DYNSEC_ADMIN_PASSWORD=//p' "$env_file" | tail -1)
[ -n "$DYNSEC_ADMIN_PASSWORD" ] || fail "DYNSEC_ADMIN_PASSWORD не задан в $env_file"
read -r -a compose <<<"${RF_COMPOSE:-docker compose --env-file $env_file -f docker-compose.yml -f docker-compose.vps.yml}"
pw_file=vps/out/backend-mqtt-password

in_broker() {
  {
    broker_opts_begin
    broker_opts_ctrl "$DYNSEC_ADMIN_PASSWORD"
    cat
  } | "${compose[@]}" exec -T mosquitto sh -s
}

existing=$(echo 'ctrl dynsec listClients' | in_broker) || fail "не удалось получить список клиентов DynSec"
grep -qx admin <<<"$existing" || fail "брокер не отвечает как admin (listClients)"

umask 077
mkdir -p vps/out
new_pw=""
if ! grep -qx backend <<<"$existing"; then
  new_pw=$(openssl rand -base64 32 | tr -d '\n')
  # Файл — до создания клиента: при обрыве пароль не потеряется (повторный запуск увидит клиента и файл)
  printf '%s\n' "$new_pw" >"$pw_file"
  chmod 600 "$pw_file"
fi

script=$(mktemp)
trap 'rm -f "$script"' EXIT
{
  cat <<'SH'
set -eu
run() {
  out="$(ctrl dynsec "$@" 2>&1)" || { echo "FAIL: dynsec $1 $2: $out"; exit 1; }
  case "$out" in *rror*) echo "FAIL: dynsec $1 $2: $out"; exit 1 ;; esac
}
try() { ctrl dynsec "$@" >/dev/null 2>&1 || true; }
has_role() { ctrl dynsec listRoles 2>&1 | grep -qx "$1"; }
SH
  cat mosquitto/dynsec-roles.sh
  if [ -n "$new_pw" ]; then
    broker_create_client backend "$new_pw" -i backend
    echo "run addClientRole backend backend-service"
  fi
} >"$script"
in_broker <"$script" || fail "настройка DynSec не завершилась"

if [ -n "$new_pw" ]; then
  echo "DynSec: учётка backend создана, пароль — $pw_file"
elif [ ! -s "$pw_file" ]; then
  echo "WARN: клиент backend уже есть, но нет $pw_file (пароль не менялся)" >&2
fi
echo "DynSec: роли device и backend-service готовы"
