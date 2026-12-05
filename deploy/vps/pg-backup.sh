#!/bin/sh
# Ежедневный бэкап БД VPS (ДМ13.3, разд. 4.6): контейнер pg-backup (образ Postgres стенда) раз в сутки в
# ${RF_BACKUP_HOUR}:00 по TZ делает `pg_dump -Fc` в /backups/daily (файлы 600), по воскресеньям копирует дамп в
# /backups/weekly; хранит ${RF_BACKUP_DAILY} дневных и ${RF_BACKUP_WEEKLY} недельных. Пароль БД — из секрета, в argv
# не попадает (PGPASSFILE). Разовый запуск: docker compose … exec pg-backup /bin/sh /pg-backup.sh --now
set -eu
umask 077
HOUR=${RF_BACKUP_HOUR:-3}
DAILY=${RF_BACKUP_DAILY:-7}
WEEKLY=${RF_BACKUP_WEEKLY:-4}
ROOT=/backups
mkdir -p "$ROOT/daily" "$ROOT/weekly"

passfile=$(mktemp)
trap 'rm -f "$passfile"' EXIT INT TERM
printf 'postgres:5432:restofleet:restofleet:%s\n' "$(cat /run/secrets/postgres-password)" >"$passfile"
chmod 600 "$passfile"
export PGPASSFILE="$passfile"

prune() {
  # Оставить $2 самых новых файлов каталога $1
  ls -1t "$1"/restofleet-*.dump 2>/dev/null | tail -n +"$(($2 + 1))" | while IFS= read -r old; do rm -f "$old"; done
}

backup() {
  stamp=$(date '+%Y%m%d-%H%M%S')
  file="$ROOT/daily/restofleet-$stamp.dump"
  pg_dump -h postgres -U restofleet -d restofleet -Fc -f "$file.part"
  mv "$file.part" "$file"
  chmod 600 "$file"
  if [ "$(date '+%u')" = 7 ]; then
    cp "$file" "$ROOT/weekly/" && chmod 600 "$ROOT/weekly/$(basename "$file")"
  fi
  prune "$ROOT/daily" "$DAILY"
  prune "$ROOT/weekly" "$WEEKLY"
  echo "backup: $(basename "$file") $(wc -c <"$file") bytes"
}

if [ "${1:-}" = "--now" ]; then
  backup
  exit 0
fi

echo "pg-backup: daily at ${HOUR}:00 ($(date '+%Z')), keep ${DAILY} daily + ${WEEKLY} weekly"
while true; do
  now=$(date '+%s')
  at=$(printf '%02d:00' "$HOUR")
  next=$(date -d "$at" '+%s' 2>/dev/null || date -d "today $at" '+%s')
  [ "$next" -le "$now" ] && next=$((next + 86400))
  sleep $((next - now))
  backup || echo "pg-backup: backup failed" >&2
done
