#!/usr/bin/env bash
# Smoke бэкенда на живом стенде (КМ2b, план 2.4; приёмка КМ2). Предусловие — стенд поднят:
#   ./prepare-stand.sh && docker compose --profile dev up -d --wait
# Сценарий: health через nginx (HTTPS, CA стенда) → вход admin → ресторан → код → POST /provision →
# status + телеметрия учёткой устройства по MQTT (TLS, внутри контейнера mosquitto) → устройство online и телеметрия
# в API → PUT shadow → retained desired у брокера → команда → cmd/req у устройства → cmd/res → succeeded →
# перезапуск брокера: бэкенд переподключается, и телеметрия, опубликованная после перезапуска, доходит до БД (V-1) →
# вывод из эксплуатации → учётка не подключается → в логах бэкенда и в выводе нет ни одного секрета (числом).
# Перезапуск брокера рвёт и другие MQTT-сессии стенда (агенты переподключатся).
# Пароли и токены — только в файлах 600 во временном каталоге и в контейнере брокера на время проверки; в argv
# процессов хоста они не попадают (printf и подстановки — встроенные в bash, curl читает заголовки и тела из файлов).
set -euo pipefail
cd "$(dirname "$0")"

# Профиль (V-3, реш. 799): RF_COMPOSE — команда compose стенда (по умолчанию `docker compose`, стенд разработки),
# RF_SECRETS_DIR — каталог паролей (по умолчанию out). VPS-профиль: `vps/local-vps.sh test backend|security` или
# RF_COMPOSE="docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml" RF_SECRETS_DIR=vps/out
read -r -a compose <<<"${RF_COMPOSE:-docker compose}"
secrets="${RF_SECRETS_DIR:-out}"

BASE="${RF_BASE_URL:-https://localhost:8443}"
CA=certs/out/public/ca.crt
tmp="$(mktemp -d)"
chmod 700 "$tmp"
umask 077
log="$tmp/out.log"
broker_opts=/tmp/rfsmoke
passed=0

cleanup() {
  "${compose[@]}" exec -T mosquitto rm -rf "$broker_opts" >/dev/null 2>&1 || true
  rm -rf "$tmp"
}
trap cleanup EXIT

say() { printf '%s\n' "$*" | tee -a "$log"; }
pass() { passed=$((passed + 1)); say "PASS $passed: $*"; }
fail() { say "FAIL: $*"; exit 1; }

# JSON-поле из файла: python3 -I, путь через точку, индексы — числа
jget() { python3 -I -c 'import json,sys
v=json.load(open(sys.argv[1]))
for k in sys.argv[2].split("."):
    v=v[int(k)] if isinstance(v,list) else v.get(k) if isinstance(v,dict) else None
    if v is None: break
print("" if v is None else (json.dumps(v) if isinstance(v,(dict,list)) else str(v).lower() if isinstance(v,bool) else v))' "$1" "$2"; }

# api METHOD PATH [файл тела] [auth] → код ответа; тело ответа — в $tmp/resp
api() {
  local method="$1" path="$2" body="${3:-}" auth="${4:-}"
  local args=(-sS --max-time 15 --cacert "$CA" -o "$tmp/resp" -w '%{http_code}' -X "$method")
  [ -n "$body" ] && args+=(-H 'Content-Type: application/json' --data-binary "@$body")
  [ -n "$auth" ] && args+=(-H "@$tmp/auth-header")
  curl "${args[@]}" "$BASE$path" || echo 000
}

# Учётка устройства — в файлы опций mosquitto_pub/mosquitto_sub внутри контейнера брокера (через stdin)
broker_login() {
  {
    printf 'umask 077\nmkdir -p %s\n' "$broker_opts"
    for tool in mosquitto_pub mosquitto_sub; do
      printf "cat > %s/%s <<'EOF'\n-h localhost\n-p 8883\n-V mqttv5\n--cafile /mosquitto/certs/ca.crt\n-u %s\n-P %s\n-i %s\nEOF\n" \
        "$broker_opts" "$tool" "$device_id" "$(cat "$tmp/device-password")" "$device_id"
    done
  } | "${compose[@]}" exec -T mosquitto sh -s
}
as_device() { "${compose[@]}" exec -T -e XDG_CONFIG_HOME="$broker_opts" mosquitto "$@"; }

[ -s "$secrets/admin-password" ] || fail "нет $secrets/admin-password (./prepare-stand.sh или vps/local-vps.sh)"
[ -s "$CA" ] || fail "нет $CA (./prepare-stand.sh)"

# --- 1. health через nginx: бэкенд, БД и брокер (TLS backend → mosquitto:8883) ---
code="$(api GET /health)"
[ "$code" = 200 ] || fail "GET /health → $code (бэкенд не поднят или нездоров)"
[ "$(jget "$tmp/resp" components.database)" = true ] && [ "$(jget "$tmp/resp" components.broker)" = true ] \
  || fail "health: $(cat "$tmp/resp")"
pass "GET /health через nginx 8443: database и broker в порядке"
[ "$(api GET /api/v1/devices)" = 401 ] || fail "GET /devices без токена не 401"
pass "без токена — 401"

# --- 2. вход admin ---
printf '{"login":"admin","password":"%s"}' "$(cat "$secrets/admin-password")" >"$tmp/login.json"
[ "$(api POST /api/v1/auth/login "$tmp/login.json")" = 200 ] || fail "вход admin: $(jget "$tmp/resp" code)"
printf 'Authorization: Bearer %s\n' "$(jget "$tmp/resp" accessToken)" >"$tmp/auth-header"
jget "$tmp/resp" accessToken >"$tmp/access-token"
jget "$tmp/resp" refreshToken >"$tmp/refresh-token"
pass "вход admin (JWT)"

# --- 2a. сессии (реш. 417): ротация, повтор погашенного refresh, выход; WebSocket только с заголовком ---
printf '{"refreshToken":"%s"}' "$(cat "$tmp/refresh-token")" >"$tmp/refresh1.json"
[ "$(api POST /api/v1/auth/refresh "$tmp/refresh1.json")" = 200 ] || fail "refresh: $(jget "$tmp/resp" code)"
jget "$tmp/resp" refreshToken >"$tmp/refresh-token-2"
pass "POST /auth/refresh: новая пара"
# Окно повтора (реш. 531, RV-4): ответ потерян, преемник не использован → тот же токен даёт новую пару
[ "$(api POST /api/v1/auth/refresh "$tmp/refresh1.json")" = 200 ] || fail "повтор refresh в окне не 200: $(jget "$tmp/resp" code)"
jget "$tmp/resp" refreshToken >"$tmp/refresh-token-3"
printf '{"refreshToken":"%s"}' "$(cat "$tmp/refresh-token-3")" >"$tmp/refresh2.json"
pass "повтор refresh в окне 60 с при неиспользованном преемнике → 200 (потерянный ответ)"
[ "$(api POST /api/v1/auth/refresh "$tmp/refresh2.json")" = 200 ] || fail "refresh новой пары: $(jget "$tmp/resp" code)"
jget "$tmp/resp" refreshToken >"$tmp/refresh-token-4"
printf '{"refreshToken":"%s"}' "$(cat "$tmp/refresh-token-4")" >"$tmp/refresh3.json"
# Преемник уже использован → повтор исходного токена — признак кражи (реш. 239)
[ "$(api POST /api/v1/auth/refresh "$tmp/refresh1.json")" = 401 ] || fail "повтор refresh после использования преемника не 401"
[ "$(api POST /api/v1/auth/refresh "$tmp/refresh3.json")" = 401 ] || fail "после повтора погашенного свежий refresh жив"
pass "повтор refresh после использования преемника → 401 и отзыв всех токенов пользователя"
if [ -s "$secrets/support-password" ]; then
  printf '{"login":"support","password":"%s"}' "$(cat "$secrets/support-password")" >"$tmp/login-support.json"
  [ "$(api POST /api/v1/auth/login "$tmp/login-support.json")" = 200 ] || fail "вход support: $(jget "$tmp/resp" code)"
  printf '{"refreshToken":"%s"}' "$(jget "$tmp/resp" refreshToken)" >"$tmp/refresh-support.json"
  jget "$tmp/resp" refreshToken >"$tmp/refresh-token-support"
  [ "$(api POST /api/v1/auth/logout "$tmp/refresh-support.json")" = 204 ] || fail "logout не 204"
  [ "$(api POST /api/v1/auth/refresh "$tmp/refresh-support.json")" = 401 ] || fail "refresh после logout не 401"
  pass "вход support, POST /auth/logout → 204, refresh после выхода → 401"
else
  say "SKIP вход support: нет $secrets/support-password (./prepare-stand.sh)"
fi
ws_code="$(curl -sS --max-time 10 --cacert "$CA" -o /dev/null -w '%{http_code}' --http1.1 \
  -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Version: 13' \
  -H 'Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==' "$BASE/api/v1/ws" || echo 000)"
[ "$ws_code" = 401 ] || fail "upgrade /api/v1/ws без токена → $ws_code, ожидался 401"
pass "upgrade /api/v1/ws без токена → 401"

# --- 3. ресторан и код регистрации ---
suffix="$(date +%s)"
# Один ресторан SMOKE на все прогоны (V-10, реш. 540): удаления ресторанов в API нет, а новый ресторан на каждый
# прогон копился в списках консоли. Если он уже есть (409), берётся его id; устройство прогона выводится в шаге 9.
printf '{"code":"SMOKE","name":"Smoke (test-backend.sh)","city":"Тест","timezone":"Europe/Moscow"}' >"$tmp/restaurant.json"
created="$(api POST /api/v1/restaurants "$tmp/restaurant.json" auth)"
case "$created" in
  201) restaurant_id="$(jget "$tmp/resp" id)" ;;
  409)
    [ "$(api GET /api/v1/restaurants "" auth)" = 200 ] || fail "список ресторанов: $(cat "$tmp/resp")"
    restaurant_id="$(python3 -I -c 'import json,sys
print(next((r["id"] for r in json.load(open(sys.argv[1]))["items"] if r["code"] == "SMOKE"), ""))' "$tmp/resp")"
    ;;
  *) fail "ресторан: $(cat "$tmp/resp")" ;;
esac
[ -n "$restaurant_id" ] || fail "ресторан SMOKE не найден"
pass "ресторан SMOKE готов (повторный прогон его не дублирует)"
printf '{"restaurantId":"%s","role":"kitchen","name":"Smoke-кухня"}' "$restaurant_id" >"$tmp/token.json"
[ "$(api POST /api/v1/provisioning/tokens "$tmp/token.json" auth)" = 201 ] || fail "код: $(jget "$tmp/resp" code)"
jget "$tmp/resp" code >"$tmp/provisioning-code"
pass "код регистрации выпущен"

# --- 4. провижининг (как агент: HTTPS через nginx с CA стенда, без JWT) ---
printf '{"code":"%s","deviceInfo":{"model":"smoke","manufacturer":"RestoFleet","osVersion":"16","apiLevel":36},"agentVersion":"smoke"}' \
  "$(cat "$tmp/provisioning-code")" >"$tmp/provision.json"
[ "$(api POST /api/v1/provision "$tmp/provision.json")" = 201 ] || fail "provision: $(jget "$tmp/resp" code)"
device_id="$(jget "$tmp/resp" deviceId)"
jget "$tmp/resp" password >"$tmp/device-password"
[ "$(jget "$tmp/resp" role)" = kitchen ] || fail "роль не kitchen"
[ "$(jget "$tmp/resp" mqtt.port)" = 8883 ] || fail "порт брокера не 8883"
pass "POST /provision → $device_id (kitchen, брокер $(jget "$tmp/resp" mqtt.host):8883)"
[ "$(api POST /api/v1/provision "$tmp/provision.json")" = 409 ] || fail "повторный provision тем же кодом не 409"
pass "погашенный код — 409 token_used"

# --- 5. MQTT учёткой устройства: status online + телеметрия ---
broker_login
now_ms="$(python3 -I -c 'import time; print(int(time.time()*1000))')"
printf '{"state":"online","ts":%s,"connId":"smoke-%s","agentVersion":"smoke","mode":"normal","device":{"model":"smoke","manufacturer":"RestoFleet","osVersion":"16","apiLevel":36}}' \
  "$now_ms" "$suffix" | as_device mosquitto_pub -t "rf/v1/dev/$device_id/status" -q 1 -r -s
printf '{"ts":%s,"seq":1,"battery":{"level":55,"charging":true,"tempC":31.5},"storage":{"freeMb":4096}}' "$now_ms" \
  | as_device mosquitto_pub -t "rf/v1/dev/$device_id/telemetry" -q 1 -s
pass "status online и телеметрия опубликованы учёткой устройства (TLS, clientId = deviceId)"

status=""
for _ in $(seq 1 30); do
  api GET "/api/v1/devices/$device_id" "" auth >/dev/null
  status="$(jget "$tmp/resp" device.status)"
  [ "$status" = online ] && [ -n "$(jget "$tmp/resp" lastTelemetry.ts)" ] && break
  sleep 0.5
done
[ "$status" = online ] || fail "устройство не online: $status"
pass "GET /devices/{id}: online, последняя телеметрия есть"
[ "$(api GET "/api/v1/devices/$device_id/telemetry?metric=batteryLevel" "" auth)" = 200 ] || fail "история телеметрии"
[ "$(jget "$tmp/resp" items.0.ts)" = "$now_ms" ] && [ "$(jget "$tmp/resp" items.0.batteryLevel)" = 55 ] \
  || fail "телеметрия не записана: $(cat "$tmp/resp")"
pass "телеметрия в GET /devices/{id}/telemetry (ts и заряд совпали)"

# --- 6. тень: PUT → retained desired у брокера ---
printf '{"telemetry":{"intervalSec":60}}' >"$tmp/shadow.json"
[ "$(api PUT "/api/v1/devices/$device_id/shadow" "$tmp/shadow.json" auth)" = 200 ] || fail "PUT shadow: $(cat "$tmp/resp")"
[ "$(jget "$tmp/resp" desiredVersion)" = 2 ] && [ "$(jget "$tmp/resp" published)" = true ] \
  || fail "PUT shadow: версия/публикация $(cat "$tmp/resp")"
pass "PUT shadow: desiredVersion 2, опубликовано"
as_device mosquitto_sub -t "rf/v1/dev/$device_id/shadow/desired" -C 1 -W 5 >"$tmp/desired.json" \
  || fail "retained desired не получен"
[ "$(jget "$tmp/desired.json" version)" = 2 ] && [ "$(jget "$tmp/desired.json" telemetry.intervalSec)" = 60 ] \
  || fail "retained desired: $(cat "$tmp/desired.json")"
pass "retained desired v2 (intervalSec 60) у брокера"

# --- 6b. V-2: цель пробы без необязательного reference (пример K3.md) → reported, как его пишет агент
# (JsonPayloadEncoder: все поля ProbeTargetDto, reference: false по умолчанию) → delta пуста ---
printf '{"probes":[{"id":"api","type":"http","url":"https://10.0.2.2:18443/health","intervalSec":30,"timeoutMs":3000,"failThreshold":3}]}' \
  >"$tmp/probes.json"
[ "$(api PUT "/api/v1/devices/$device_id/shadow" "$tmp/probes.json" auth)" = 200 ] || fail "PUT shadow probes: $(cat "$tmp/resp")"
[ "$(jget "$tmp/resp" desiredVersion)" = 3 ] || fail "PUT shadow probes: версия $(jget "$tmp/resp" desiredVersion)"
python3 -I - "$tmp/resp" "$now_ms" >"$tmp/reported.json" <<'PY'
import json, sys
shadow = json.load(open(sys.argv[1]))
doc, version = dict(shadow["desired"]), shadow["desiredVersion"]
doc["probes"] = [dict(p, reference=p.get("reference", False)) for p in doc.get("probes", [])]
doc.update(version=version, appliedVersion=version, appliedAt=int(sys.argv[2]), errors=[])
print(json.dumps(doc))
PY
as_device mosquitto_pub -t "rf/v1/dev/$device_id/shadow/reported" -q 1 -s <"$tmp/reported.json"
reported=""
for _ in $(seq 1 30); do
  api GET "/api/v1/devices/$device_id/shadow" "" auth >/dev/null
  reported="$(jget "$tmp/resp" reportedVersion)"
  [ "$reported" = 3 ] && break
  sleep 0.5
done
[ "$reported" = 3 ] && [ "$(jget "$tmp/resp" delta)" = '{}' ] && [ "$(jget "$tmp/resp" pending)" = false ] \
  || fail "reported v3 с reference: false — delta не пуста: $(jget "$tmp/resp" delta)"
pass "проба без reference: reported v3 эхом агента, delta пуста"

# --- 7. команда → cmd/req у устройства → cmd/res → succeeded ---
as_device mosquitto_sub -t "rf/v1/dev/$device_id/cmd/req" -q 1 -C 1 -W 20 >"$tmp/cmd-req.json" &
sub_pid=$!
sleep 2
printf '{"type":"ping","ttlSec":120}' >"$tmp/cmd.json"
[ "$(api POST "/api/v1/devices/$device_id/commands" "$tmp/cmd.json" auth)" = 201 ] || fail "команда: $(cat "$tmp/resp")"
cmd_id="$(jget "$tmp/resp" cmdId)"
wait "$sub_pid" || fail "cmd/req не пришёл подписчику-устройству"
[ "$(jget "$tmp/cmd-req.json" cmdId)" = "$cmd_id" ] && [ -n "$(jget "$tmp/cmd-req.json" expiresAt)" ] \
  || fail "cmd/req: $(cat "$tmp/cmd-req.json")"
pass "команда ping → cmd/req у устройства (cmdId, expiresAt)"
for st in received succeeded; do
  printf '{"cmdId":"%s","status":"%s","ts":%s,"result":{"deviceTime":"%s"}}' "$cmd_id" "$st" "$now_ms" "$now_ms" \
    | as_device mosquitto_pub -t "rf/v1/dev/$device_id/cmd/res" -q 1 -s
done
cmd_status=""
for _ in $(seq 1 30); do
  api GET "/api/v1/commands/$cmd_id" "" auth >/dev/null
  cmd_status="$(jget "$tmp/resp" status)"
  [ "$cmd_status" = succeeded ] && break
  sleep 0.5
done
[ "$cmd_status" = succeeded ] || fail "команда не succeeded: $cmd_status"
pass "cmd/res received + succeeded → GET /commands/{cmdId}: succeeded"

# --- 8. перезапуск брокера: бэкенд переподключается по TLS с той же учёткой и постоянной сессией, подписывается
# заново и снова принимает данные устройств (V-1: Mosquitto 2.1.2 не восстанавливает shared-подписки из persistence,
# «health broker = true» без подписок приём не доказывает — проверяется запись новой телеметрии в БД) ---
"${compose[@]}" restart mosquitto >/dev/null 2>&1
broker=""
for _ in $(seq 1 60); do
  api GET /health >/dev/null
  broker="$(jget "$tmp/resp" components.broker)"
  [ "$broker" = true ] && break
  sleep 1
done
[ "$broker" = true ] || fail "после перезапуска брокера бэкенд не переподключился"
pass "перезапуск mosquitto: бэкенд переподключился и подписан (health broker = true)"
after_ms="$(python3 -I -c 'import time; print(int(time.time()*1000))')"
printf '{"ts":%s,"seq":2,"battery":{"level":54,"charging":true,"tempC":31.0}}' "$after_ms" \
  | as_device mosquitto_pub -t "rf/v1/dev/$device_id/telemetry" -q 1 -s
last=""
for _ in $(seq 1 30); do
  api GET "/api/v1/devices/$device_id" "" auth >/dev/null
  last="$(jget "$tmp/resp" lastTelemetry.ts)"
  [ "$last" = "$after_ms" ] && break
  sleep 0.5
done
[ "$last" = "$after_ms" ] || fail "приём не восстановился: телеметрия после перезапуска брокера не записана (последняя: $last)"
pass "после перезапуска брокера телеметрия устройства снова доходит до БД"

# --- 8a. роли и доступ (ДМ2, реш. 612, 613): /me трёх ролей, наблюдатель, опасная команда ---
# as_user <файл заголовка> METHOD PATH [тело] → код; заголовок admin восстанавливается
as_user() {
  local header="$1"; shift
  cp "$tmp/auth-header" "$tmp/auth-header.admin"
  cp "$header" "$tmp/auth-header"
  local code; code="$(api "$1" "$2" "${3:-}" auth)"
  cp "$tmp/auth-header.admin" "$tmp/auth-header"
  echo "$code"
}
user_header() { # user_header <login> <файл пароля> <файл заголовка>
  printf '{"login":"%s","password":"%s"}' "$1" "$(cat "$2")" >"$tmp/login-$1.json"
  [ "$(api POST /api/v1/auth/login "$tmp/login-$1.json")" = 200 ] || fail "вход $1: $(jget "$tmp/resp" code)"
  printf 'Authorization: Bearer %s\n' "$(jget "$tmp/resp" accessToken)" >"$3"
  jget "$tmp/resp" accessToken >>"$tmp/role-tokens"
}
if [ -s "$secrets/observer-password" ] && [ -s "$secrets/support-password" ]; then
  user_header support "$secrets/support-password" "$tmp/auth-support"
  user_header observer "$secrets/observer-password" "$tmp/auth-observer"
  [ "$(api GET /api/v1/me "" auth)" = 200 ] && [ "$(jget "$tmp/resp" role)" = admin ] || fail "/me admin: $(cat "$tmp/resp")"
  [ "$(as_user "$tmp/auth-support" GET /api/v1/me)" = 200 ] && [ "$(jget "$tmp/resp" role)" = support ] \
    || fail "/me support: $(cat "$tmp/resp")"
  [ "$(as_user "$tmp/auth-observer" GET /api/v1/me)" = 200 ] && [ "$(jget "$tmp/resp" role)" = observer ] \
    || fail "/me observer: $(cat "$tmp/resp")"
  pass "GET /me: admin, support, observer"
  printf '{"name":"x"}' >"$tmp/patch-name.json"
  [ "$(as_user "$tmp/auth-observer" PATCH "/api/v1/restaurants/$restaurant_id" "$tmp/patch-name.json")" = 403 ] \
    || fail "observer PATCH ресторана не 403"
  [ "$(as_user "$tmp/auth-observer" GET "/api/v1/devices/$device_id")" = 404 ] \
    || fail "observer видит устройство чужого ресторана (SMOKE)"
  pass "observer: правка → 403, устройство чужого ресторана → 404"
  printf '{"type":"reboot","ttlSec":60}' >"$tmp/reboot.json"
  [ "$(as_user "$tmp/auth-support" POST "/api/v1/devices/$device_id/commands" "$tmp/reboot.json")" = 403 ] \
    || fail "support reboot не 403"
  [ "$(api POST "/api/v1/devices/$device_id/commands" "$tmp/reboot.json" auth)" = 428 ] || fail "reboot без подтверждения не 428"
  jget "$tmp/resp" confirmToken >"$tmp/confirm-token"
  printf 'X-RF-Confirm: %s\n' "$(cat "$tmp/confirm-token")" >>"$tmp/auth-header"
  [ "$(api POST "/api/v1/devices/$device_id/commands" "$tmp/reboot.json" auth)" = 201 ] || fail "reboot с подтверждением: $(cat "$tmp/resp")"
  [ "$(api POST "/api/v1/devices/$device_id/commands" "$tmp/reboot.json" auth)" = 412 ] || fail "повтор токена не 412"
  sed -i.bak '/^X-RF-Confirm/d' "$tmp/auth-header"
  pass "опасная команда: support → 403, admin → 428 → 201, повтор токена → 412"
  [ "$(api GET "/api/v1/audit?objectType=command&limit=5" "" auth)" = 200 ] || fail "GET /audit: $(cat "$tmp/resp")"
  [ "$(as_user "$tmp/auth-observer" GET /api/v1/audit)" = 403 ] || fail "observer /audit не 403"
  pass "аудит: admin читает, observer → 403"
else
  say "SKIP роли: нет $secrets/support-password или $secrets/observer-password (./prepare-stand.sh)"
fi

# --- 8b. рестораны, профили, правила (ДМ4, реш. 618–620, 653): часы → правка → аудит; профиль → «X из Y» ---
printf '{"workHours":{"days":{"mon":[{"from":"09:00","to":"18:00"}],"fri":[{"from":"22:00","to":"02:00"}]}}}' >"$tmp/hours.json"
[ "$(api PATCH "/api/v1/restaurants/$restaurant_id" "$tmp/hours.json" auth)" = 200 ] || fail "рабочие часы: $(cat "$tmp/resp")"
[ "$(api GET "/api/v1/audit?objectType=restaurant&objectId=$restaurant_id&limit=1" "" auth)" = 200 ] \
  && grep -q 'restaurant.update' "$tmp/resp" || fail "правка ресторана не в аудите"
printf '{"document":{"telemetry":{"intervalSec":45}},"expectedVersion":%s}' \
  "$( [ "$(api GET "/api/v1/param-profiles/restaurant/$restaurant_id" "" auth)" = 200 ] && jget "$tmp/resp" version || echo 0)" \
  >"$tmp/profile.json"
[ "$(api PUT "/api/v1/param-profiles/restaurant/$restaurant_id" "$tmp/profile.json" auth)" = 200 ] \
  || fail "профиль ресторана: $(cat "$tmp/resp")"
[ "$(api GET "/api/v1/param-profiles/restaurant/$restaurant_id/applied" "" auth)" = 200 ] || fail "applied"
applied="$(jget "$tmp/resp" applied) из $(jget "$tmp/resp" total)"
[ -n "$(jget "$tmp/resp" total)" ] || fail "applied без total: $(cat "$tmp/resp")"
[ "$(api GET /api/v1/alert-rules/specs "" auth)" = 200 ] || fail "каталог правил"
pass "часы ресторана → аудит; профиль ресторана → применено $applied; каталог правил"

# --- 8c. TimescaleDB, доступность, отчёты (ДМ5, реш. 621, 622, 657): гипертаблицы и агрегаты созданы миграцией;
# GET /availability за 30 сут — время ответа (цель плана 5.4: ≤ 1 с при 40 ресторанах и 5 000 устройств); CSV — BOM ---
ts_objects="$("${compose[@]}" exec -T postgres psql -U restofleet -d restofleet -tAc \
  "SELECT (SELECT count(*) FROM timescaledb_information.hypertables) || '/' ||
          (SELECT count(*) FROM timescaledb_information.continuous_aggregates)" | tr -d '[:space:]')"
[ "$ts_objects" = "4/2" ] || fail "TimescaleDB: гипертаблиц/агрегатов $ts_objects (ожидалось 4/2)"
# Окно чуть короче 30 сут: «сейчас» сервера позже клиентского, ровно 30 сут превратились бы в > 30 сут (корзина — сутки)
month_ago=$(( $(date +%s) * 1000 - 30 * 86400000 + 300000 ))
started=$(python3 -I -c 'import time; print(time.monotonic())')
[ "$(api GET "/api/v1/availability?target=api&from=$month_ago" "" auth)" = 200 ] || fail "availability: $(cat "$tmp/resp")"
elapsed_ms=$(python3 -I -c 'import sys,time; print(int((time.monotonic()-float(sys.argv[1]))*1000))' "$started")
[ "$(jget "$tmp/resp" bucketSec)" = 3600 ] || fail "availability за 30 сут: корзина не 1 ч"
restaurants_n="$(python3 -I -c 'import json,sys; print(len(json.load(open(sys.argv[1]))["restaurants"]))' "$tmp/resp")"
csv_code="$(curl -sS --max-time 15 --cacert "$CA" -H "@$tmp/auth-header" -D "$tmp/csv-headers" -o "$tmp/report.csv" \
  -w '%{http_code}' "$BASE/api/v1/reports/restaurants?format=csv" || echo 000)"
[ "$csv_code" = 200 ] || fail "CSV отчёта: $csv_code"
[ "$(head -c 3 "$tmp/report.csv" | od -An -tx1 | tr -d ' \n')" = efbbbf ] || fail "CSV без BOM"
grep -qi '^content-disposition: attachment; filename="restaurants-' "$tmp/csv-headers" || fail "CSV не вложение"
[ "$(api GET /api/v1/reports/backend "" auth)" = 200 ] || fail "отчёт backend"
pass "Timescale 4/2; availability 30 сут: $restaurants_n ресторанов за $elapsed_ms мс; CSV с BOM; отчёт backend"

# --- 9. вывод из эксплуатации → учётка не подключается ---
[ "$(api DELETE "/api/v1/devices/$device_id" "" auth)" = 200 ] || fail "DELETE device: $(cat "$tmp/resp")"
[ "$(jget "$tmp/resp" device.status)" = decommissioned ] || fail "статус после вывода: $(cat "$tmp/resp")"
pass "DELETE /devices/{id}: decommissioned"
refused="$(as_device mosquitto_sub -t "rf/v1/dev/$device_id/cmd/req" -C 1 -W 5 2>&1 || true)"
grep -qiE 'not authori[sz]ed|bad user name or password|connection refused' <<<"$refused" \
  || fail "выведенная учётка подключилась: $(head -c 200 <<<"$refused")"
pass "выведенная учётка: брокер отказывает в подключении"

# --- 10. утечки: ни одного секрета в логах бэкенда и в выводе теста (только число) ---
patterns="$tmp/patterns"
{
  cat "$secrets/admin-password" "$secrets/jwt-secret" "$secrets/postgres-password" "$secrets/backend-mqtt-password"
  cat "$tmp/device-password" "$tmp/provisioning-code" "$tmp/access-token" "$tmp/refresh-token" \
    "$tmp/refresh-token-2" "$tmp/refresh-token-3" "$tmp/refresh-token-4"
  if [ -s "$tmp/refresh-token-support" ]; then cat "$tmp/refresh-token-support" "$secrets/support-password"; fi
  if [ -s "$tmp/role-tokens" ]; then cat "$tmp/role-tokens" "$tmp/confirm-token" "$secrets/observer-password"; fi
} | grep -v '^$' >"$patterns"
leaks="$("${compose[@]}" logs --no-color backend migrate 2>/dev/null | grep -cFf "$patterns" || true)"
own="$(grep -cFf "$patterns" "$log" || true)"
[ "$leaks" = 0 ] && [ "$own" = 0 ] || fail "секреты в логах: backend/migrate $leaks, вывод теста $own"
pass "утечек секретов: 0 (логи backend/migrate и вывод теста)"

say "test-backend.sh: $passed проверок PASS"
