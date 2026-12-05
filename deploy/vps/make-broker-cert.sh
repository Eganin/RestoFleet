#!/usr/bin/env bash
# Серверный сертификат брокера для VPS (ДМ13.3): SAN — домен VPS (агенты подключаются по нему) и внутреннее имя
# `mosquitto` (бэкенд внутри сети compose). Подписывает CA стенда deploy/certs/out/ca.key (его создаёт
# deploy/certs/make-ca.sh; ключ CA не копируется и не печатается). Результат — deploy/vps/out/broker/: ca.crt,
# server.crt, server.key (600), device-ca.crt — каталог, который VPS-профиль монтирует брокеру (RF_BROKER_CERTS).
#
#   deploy/vps/make-broker-cert.sh <домен>
set -euo pipefail
cd "$(dirname "$0")/.."
domain=${1:?нужен домен VPS, например fleet.example.ru}
[[ $domain =~ ^[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?$ ]] || { echo "FAIL: недопустимый домен: $domain" >&2; exit 2; }
ca=certs/out
for f in "$ca/ca.key" "$ca/ca.crt" "$ca/device-ca/device-ca.crt"; do
  [ -s "$f" ] || { echo "FAIL: нет $f — сначала deploy/certs/make-ca.sh" >&2; exit 1; }
done

umask 077
out=vps/out/broker
mkdir -p "$out"
chmod 700 vps/out "$out"
ext=$(mktemp)
csr=$(mktemp)
trap 'rm -f "$ext" "$csr"' EXIT
cat >"$ext" <<CONF
basicConstraints=critical,CA:FALSE
keyUsage=critical,digitalSignature,keyEncipherment
extendedKeyUsage=serverAuth
subjectAltName=DNS:${domain},DNS:mosquitto,DNS:localhost
CONF
openssl ecparam -name prime256v1 -genkey -noout -out "$out/server.key"
openssl req -new -key "$out/server.key" -subj "/O=RestoFleet/CN=${domain}" -out "$csr"
openssl x509 -req -in "$csr" -CA "$ca/ca.crt" -CAkey "$ca/ca.key" -CAcreateserial -days 825 -sha256 \
  -extfile "$ext" -out "$out/server.crt" 2>/dev/null
chmod 600 "$out/server.key"
cp "$ca/ca.crt" "$ca/device-ca/device-ca.crt" "$out/"
chmod 644 "$out/server.crt" "$out/ca.crt" "$out/device-ca.crt"
echo "Сертификат брокера: $out/server.crt (SAN: ${domain}, mosquitto, localhost; до $(openssl x509 -in "$out/server.crt" -noout -enddate | cut -d= -f2))"
