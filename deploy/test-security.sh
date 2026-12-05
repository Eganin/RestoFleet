#!/usr/bin/env bash
# Проверки безопасности брокера на живом стенде (ДМ3, план 3.5; реш. 616, 630). Предусловие — стенд поднят:
#   ./prepare-stand.sh && docker compose --profile dev up -d --wait
# Адреса VPS-профиля: RF_BASE_URL (https://…), RF_MTLS_PORT (8884 стенда; на VPS наружу — 8883).
# Сценарий: 1883 без TLS закрыт → устройство регистрируется с CSR (EC P-256) → mTLS 8884: сертификат + пароль —
# CONNACK 0; без сертификата, с сертификатом чужого CA, сертификат без пароля — отказ → публикация в чужой топик и в
# broadcast ресторана — 0x87 → вывод из эксплуатации: сертификат + пароль и пароль на 8883 — отказ → утечек 0.
# Клиенты MQTT — одноразовые контейнеры образа брокера в сети compose; ключи, сертификаты и пароли — во временном
# каталоге 700 (монтируется только для чтения) и удаляются в trap. В argv процессов хоста секретов нет.
set -euo pipefail
cd "$(dirname "$0")"

# Профиль (V-3, реш. 799): RF_COMPOSE — команда compose стенда (по умолчанию `docker compose`, стенд разработки),
# RF_SECRETS_DIR — каталог паролей (по умолчанию out). VPS-профиль: `vps/local-vps.sh test backend|security` или
# RF_COMPOSE="docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml" RF_SECRETS_DIR=vps/out
read -r -a compose <<<"${RF_COMPOSE:-docker compose}"
secrets="${RF_SECRETS_DIR:-out}"

BASE="${RF_BASE_URL:-https://localhost:8443}"
MTLS_PORT="${RF_MTLS_PORT:-8884}"
CA=certs/out/public/ca.crt
IMAGE=eclipse-mosquitto:2.1.2-alpine
tmp="$(mktemp -d)"
chmod 700 "$tmp"
umask 077
log="$tmp/out.log"
passed=0

cleanup() { rm -rf "$tmp"; }
trap cleanup EXIT

say() { printf '%s\n' "$*" | tee -a "$log"; }
pass() { passed=$((passed + 1)); say "PASS $passed: $*"; }
fail() { say "FAIL: $*"; exit 1; }

jget() { python3 -I -c 'import json,sys
v=json.load(open(sys.argv[1]))
for k in sys.argv[2].split("."):
    v=v.get(k) if isinstance(v,dict) else None
print("" if v is None else v)' "$1" "$2"; }

api() {
  local method="$1" path="$2" body="${3:-}" auth="${4:-}"
  local args=(-sS --max-time 15 --cacert "$CA" -o "$tmp/resp" -w '%{http_code}' -X "$method")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' --data-binary "@$body")
  [ -n "$auth" ] && args+=(-H "@$tmp/auth-header")
  curl "${args[@]}" "$BASE$path" || echo 000
}

# mqtt <аргументы mosquitto_sub/pub…> — одноразовый клиент в сети compose; файлы — из /t (только чтение). Последняя
# строка вывода — `rc=<код выхода>`: по нему и тексту проверки различают успех и вид отказа (реш. 762)
mqtt() {
  local rc=0
  "${compose[@]}" run --rm --no-deps -T -v "$tmp:/t:ro" --entrypoint "$1" mosquitto "${@:2}" 2>&1 || rc=$?
  echo "rc=$rc"
}
# Подключение к mTLS-листенеру: успешный CONNACK → таймаут ожидания сообщения (-W), отказ → текст ошибки
connect_mtls() { # connect_mtls <cert> <key> [файл опций с логином]
  local opts=()
  [ -n "${3:-}" ] && opts=(-o "/t/$3")
  mqtt mosquitto_sub -h mosquitto -p 8884 -V mqttv5 --cafile /t/ca.crt --cert "/t/$1" --key "/t/$2" \
    -i "$device_id" ${opts[@]+"${opts[@]}"} -t "rf/v1/dev/$device_id/cmd/req" -C 1 -W 3
}
# Строгие исходы (реш. 762): успех — CONNACK 0 и таймаут ожидания сообщения (код 27); отказ по паролю — CONNACK
# «Not authorized» (код 135); отказ TLS — обрыв рукопожатия (код 7) и причина OpenSSL в логе брокера после [since]
accepted() { grep -qx 'rc=27' <<<"$1" && grep -q 'Timed out' <<<"$1"; }
auth_refused() { grep -qx 'rc=135' <<<"$1" && grep -qiE 'not authori[sz]ed' <<<"$1"; }
tls_refused() { # tls_refused <вывод> <since> <причина OpenSSL>
  grep -qx 'rc=7' <<<"$1" && "${compose[@]}" logs --no-color --since "$2" mosquitto 2>/dev/null | grep -qF "$3"
}
now_utc() { date -u +%Y-%m-%dT%H:%M:%SZ; }

[ -s "$secrets/admin-password" ] || fail "нет $secrets/admin-password (./prepare-stand.sh или vps/local-vps.sh)"
[ -s certs/out/device-ca/device-ca.crt ] || fail "нет CA устройств (./prepare-stand.sh, ДМ3)"
cp "$CA" "$tmp/ca.crt"
chmod 644 "$tmp/ca.crt"

# --- 1. без TLS (1883) брокер не слушает ---
if (exec 3<>/dev/tcp/127.0.0.1/1883) 2>/dev/null; then fail "порт 1883 открыт"; fi
pass "1883 без TLS закрыт"

# --- 2. устройство с CSR (как агент Д): EC P-256, ключ не покидает временный каталог ---
openssl ecparam -name prime256v1 -genkey -noout -out "$tmp/device.key" 2>/dev/null
openssl req -new -key "$tmp/device.key" -subj "/CN=chosen-by-agent" -out "$tmp/device.csr" 2>/dev/null
printf '{"login":"admin","password":"%s"}' "$(cat "$secrets/admin-password")" >"$tmp/login.json"
[ "$(api POST /api/v1/auth/login "$tmp/login.json")" = 200 ] || fail "вход admin"
printf 'Authorization: Bearer %s\n' "$(jget "$tmp/resp" accessToken)" >"$tmp/auth-header"
jget "$tmp/resp" accessToken >"$tmp/access-token"
[ "$(api GET /api/v1/restaurants "" auth)" = 200 ] || fail "список ресторанов"
restaurant_id="$(python3 -I -c 'import json,sys
print(next((r["id"] for r in json.load(open(sys.argv[1]))["items"]), ""))' "$tmp/resp")"
[ -n "$restaurant_id" ] || fail "на стенде нет ресторанов (seed)"
printf '{"restaurantId":"%s","role":"kitchen","name":"security"}' "$restaurant_id" >"$tmp/token.json"
[ "$(api POST /api/v1/provisioning/tokens "$tmp/token.json" auth)" = 201 ] || fail "код регистрации"
jget "$tmp/resp" code >"$tmp/provisioning-code"
python3 -I - "$tmp/provisioning-code" "$tmp/device.csr" "$tmp/provision.json" <<'PY'
import json, sys
code = open(sys.argv[1]).read().strip()
csr = open(sys.argv[2]).read()
info = {"model": "security", "manufacturer": "RestoFleet", "osVersion": "16", "apiLevel": 36}
json.dump({"code": code, "deviceInfo": info, "agentVersion": "security", "csr": csr}, open(sys.argv[3], "w"))
PY
[ "$(api POST /api/v1/provision "$tmp/provision.json")" = 201 ] || fail "provision с CSR: $(jget "$tmp/resp" code)"
device_id="$(jget "$tmp/resp" deviceId)"
jget "$tmp/resp" password >"$tmp/device-password"
jget "$tmp/resp" certificate >"$tmp/device.crt"
[ "$(jget "$tmp/resp" mtls.port)" = "$MTLS_PORT" ] || fail "в ответе нет mTLS-листенера"
openssl verify -CAfile certs/out/device-ca/device-ca.crt "$tmp/device.crt" | grep -q ': OK$' || fail "сертификат не от CA устройств"
openssl x509 -in "$tmp/device.crt" -noout -subject | grep -q "CN *= *$device_id" || fail "CN сертификата не deviceId"
pass "POST /provision с CSR → сертификат CA устройств, CN = $device_id"
# Файл опций mosquitto_sub/pub (-o): по опции командной строки на строку, как в broker-opts.sh (реш. 716, 762)
printf -- '-u %s\n-P %s\n' "$device_id" "$(cat "$tmp/device-password")" >"$tmp/login.opts"
chmod 644 "$tmp/device.crt" "$tmp/device.key" "$tmp/login.opts"

# --- 3. mTLS: сертификат + пароль — вход; иначе отказ ---
out="$(connect_mtls device.crt device.key login.opts)"
accepted "$out" || fail "сертификат + пароль не пустили: $(tail -c 200 <<<"$out")"
pass "8884: сертификат + пароль DynSec → CONNACK 0"
out="$(connect_mtls device.crt device.key)"
auth_refused "$out" || fail "8884: сертификат без пароля — не отказ CONNACK: $(tail -c 200 <<<"$out")"
pass "8884: сертификат без пароля → отказ (реш. 630)"
since="$(now_utc)"
out="$(mqtt mosquitto_sub -h mosquitto -p 8884 -V mqttv5 --cafile /t/ca.crt -i "$device_id" -o /t/login.opts \
  -t "rf/v1/dev/$device_id/cmd/req" -C 1 -W 3)"
tls_refused "$out" "$since" "peer did not return a certificate" \
  || fail "8884 без сертификата — не отказ TLS: $(tail -c 200 <<<"$out")"
pass "8884: пароль без сертификата → отказ TLS"
openssl ecparam -name prime256v1 -genkey -noout -out "$tmp/rogue-ca.key" 2>/dev/null
openssl req -x509 -new -key "$tmp/rogue-ca.key" -subj "/CN=Rogue CA" -days 1 -out "$tmp/rogue-ca.crt" 2>/dev/null
openssl req -new -key "$tmp/device.key" -subj "/CN=$device_id" -out "$tmp/rogue.csr" 2>/dev/null
printf 'extendedKeyUsage=clientAuth\n' >"$tmp/rogue.ext"
openssl x509 -req -in "$tmp/rogue.csr" -CA "$tmp/rogue-ca.crt" -CAkey "$tmp/rogue-ca.key" -CAcreateserial -days 1 \
  -extfile "$tmp/rogue.ext" -out "$tmp/rogue.crt" 2>/dev/null
chmod 644 "$tmp/rogue.crt"
since="$(now_utc)"
out="$(connect_mtls rogue.crt device.key login.opts)"
tls_refused "$out" "$since" "certificate verify failed" \
  || fail "8884: сертификат чужого CA — не отказ TLS: $(tail -c 200 <<<"$out")"
pass "8884: сертификат чужого CA → отказ TLS"

# --- 4. ACL: чужой топик и broadcast ресторана — 0x87 ---
for topic in "rf/v1/dev/someone-else/telemetry" "rf/v1/rest/$restaurant_id/broadcast"; do
  out="$(mqtt mosquitto_pub -h mosquitto -p 8884 -V mqttv5 -q 1 -d --cafile /t/ca.crt --cert /t/device.crt \
    --key /t/device.key -i "$device_id" -o /t/login.opts -t "$topic" -m x)"
  grep -qiE 'rc135|not authori[sz]ed|reason code: 135' <<<"$out" || fail "публикация в $topic не отклонена: $(head -c 200 <<<"$out")"
done
pass "публикация в чужой топик и в broadcast ресторана → 0x87"

# --- 5. вывод из эксплуатации: ни сертификат, ни пароль больше не пускают ---
[ "$(api DELETE "/api/v1/devices/$device_id" "" auth)" = 200 ] || fail "DELETE device"
out="$(connect_mtls device.crt device.key login.opts)"
auth_refused "$out" || fail "выведенное устройство на 8884 — не отказ CONNACK: $(tail -c 200 <<<"$out")"
out="$(mqtt mosquitto_sub -h mosquitto -p 8883 -V mqttv5 --cafile /t/ca.crt -i "$device_id" -o /t/login.opts \
  -t "rf/v1/dev/$device_id/cmd/req" -C 1 -W 3)"
auth_refused "$out" || fail "выведенное устройство на 8883 — не отказ CONNACK: $(tail -c 200 <<<"$out")"
pass "выведенное устройство: 8884 и 8883 → отказ (disableClient)"

# --- 6. утечки: ни одного секрета в логах бэкенда и в выводе (только число) ---
grep -v '^$' "$tmp/device-password" "$tmp/provisioning-code" "$tmp/access-token" "$secrets/admin-password" \
  | sed 's/^[^:]*://' >"$tmp/patterns"
grep -h -v -- '-----' "$tmp/device.key" >>"$tmp/patterns"
leaks="$("${compose[@]}" logs --no-color backend mosquitto 2>/dev/null | grep -cFf "$tmp/patterns" || true)"
own="$(grep -cFf "$tmp/patterns" "$log" || true)"
[ "$leaks" = 0 ] && [ "$own" = 0 ] || fail "секреты в логах: backend/mosquitto $leaks, вывод $own"
pass "утечек секретов: 0"

say "test-security.sh: $passed проверок PASS"
