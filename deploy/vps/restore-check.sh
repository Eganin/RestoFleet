#!/usr/bin/env bash
# Проверка бэкапа VPS (ДМ13.3): последний (или заданный) дамп pg_dump -Fc восстанавливается в одноразовый контейнер
# того же образа (без портов наружу, без пароля — только локальный сокет), затем сравнивается число строк таблиц
# public с живой БД. Код возврата 0 — дамп восстановился и таблицы не пустые; расхождение счётчиков с живой БД —
# предупреждение (БД могла измениться после дампа), с --strict — ошибка. Секреты не нужны и не печатаются.
#
#   deploy/vps/restore-check.sh [--strict] [файл.dump]
# Переменные: RF_BACKUP_DIR (по умолчанию deploy/vps/out/backups), RF_COMPOSE — команда compose стека (для живых
# счётчиков; по умолчанию как в deploy.sh).
set -euo pipefail
cd "$(dirname "$0")/.."

strict=0
if [ "${1:-}" = "--strict" ]; then strict=1; shift; fi
backups=${RF_BACKUP_DIR:-vps/out/backups}
dump=${1:-$(ls -1t "$backups"/daily/restofleet-*.dump 2>/dev/null | head -1 || true)}
[ -n "$dump" ] && [ -s "$dump" ] || { echo "FAIL: нет дампа (ожидался $backups/daily/restofleet-*.dump)" >&2; exit 1; }
image=timescale/timescaledb:2.31.0-pg17
name="rf-restore-check-$$"
read -r -a compose <<<"${RF_COMPOSE:-docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml}"

cleanup() { docker rm -f "$name" >/dev/null 2>&1 || true; }
trap cleanup EXIT

echo "== восстановление $(basename "$dump") ($(wc -c <"$dump" | tr -d ' ') байт) в одноразовый контейнер"
docker run -d --rm --name "$name" --network none -e POSTGRES_HOST_AUTH_METHOD=trust -e POSTGRES_USER=restofleet \
  -e POSTGRES_DB=restofleet "$image" >/dev/null
for _ in $(seq 1 60); do
  docker exec "$name" pg_isready -U restofleet -d restofleet >/dev/null 2>&1 && break
  sleep 1
done
docker exec "$name" pg_isready -U restofleet -d restofleet >/dev/null || { echo "FAIL: Postgres не поднялся" >&2; exit 1; }
# Образ после initdb перезапускает сервер: дождаться второго старта
sleep 3
for _ in $(seq 1 30); do
  docker exec "$name" pg_isready -U restofleet -d restofleet >/dev/null 2>&1 && break
  sleep 1
done
docker cp "$dump" "$name:/tmp/restore.dump"

psql_check() { docker exec -i "$name" psql -v ON_ERROR_STOP=1 -qAt -U restofleet -d restofleet "$@"; }
psql_check -c "CREATE EXTENSION IF NOT EXISTS timescaledb" >/dev/null
psql_check -c "SELECT timescaledb_pre_restore()" >/dev/null
docker exec "$name" pg_restore --exit-on-error --no-owner -U restofleet -d restofleet /tmp/restore.dump
psql_check -c "SELECT timescaledb_post_restore()" >/dev/null

count_sql="SELECT string_agg(format('%s %s', t, (xpath('/row/c/text()',
  query_to_xml(format('SELECT count(*) AS c FROM public.%I', t), false, true, '')))[1]::text), E'\n' ORDER BY t)
  FROM (SELECT tablename AS t FROM pg_tables WHERE schemaname = 'public') s"
restored=$(psql_check -c "$count_sql")
tables=$(printf '%s\n' "$restored" | grep -c . || true)
[ "$tables" -gt 0 ] || { echo "FAIL: в восстановленной БД нет таблиц" >&2; exit 1; }

live=$("${compose[@]}" exec -T postgres psql -qAt -U restofleet -d restofleet -c "$count_sql" 2>/dev/null || true)
mismatch=0
printf '%-32s %12s %12s\n' "таблица" "дамп" "живая БД"
while read -r table rows; do
  [ -n "$table" ] || continue
  now=$(printf '%s\n' "$live" | awk -v t="$table" '$1 == t { print $2 }')
  printf '%-32s %12s %12s\n' "$table" "$rows" "${now:--}"
  if [ -n "$now" ] && [ "$now" != "$rows" ]; then mismatch=$((mismatch + 1)); fi
done <<<"$restored"

if [ "$mismatch" -gt 0 ]; then
  echo "WARN: у $mismatch таблиц число строк отличается от живой БД (изменения после дампа?)"
  [ "$strict" = 1 ] && exit 1
fi
echo "OK: дамп восстановлен, таблиц: $tables"
