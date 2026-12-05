# RestoFleet на VPS — пошаговая инструкция

VPS-профиль — тот же `docker compose`, что и стенд, плюс переопределение `deploy/docker-compose.vps.yml`
(разд. 4.6 `docs/stages/3-diploma.md`, реш. 601). Наружу — только HTTPS (443) и MQTT с клиентским сертификатом (8883);
сид-данных нет: рестораны заводятся в Desktop-консоли.

## 1. Сервер

- VPS **4 vCPU / 8 ГБ ОЗУ**, диск ≥ 40 ГБ SSD, Ubuntu 24.04 LTS (или Debian 12).
- Пользователь с sudo, вход по SSH-ключу; firewall — `firewall.md` (ufw + цепочка `DOCKER-USER`).
- Docker Engine и плагин compose v2 (≥ 2.24 — нужны теги `!override`/`!reset`):

```bash
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker "$USER"     # перелогиниться
docker compose version
```

- Часовой пояс (бэкап в 03:00 по нему): `sudo timedatectl set-timezone Europe/Moscow`.

## 2. Домен и сертификат HTTPS

1. A-запись DNS `fleet.example.ru` → IP сервера (имя — пример).
2. Сертификат Let's Encrypt (порт 80 нужен только на время выпуска и продления):

```bash
sudo apt-get install -y certbot
sudo ufw allow 80/tcp
sudo certbot certonly --standalone -d fleet.example.ru
sudo ufw delete allow 80/tcp
```

Продление — `certbot renew` по таймеру systemd; после продления перечитать сертификат nginx:
`sudo sh -c 'echo "deploy-hook = docker restart restofleet-apk-host-1" >> /etc/letsencrypt/cli.ini'`.

## 3. Код и CA брокера

```bash
git clone <репозиторий> restofleet && cd restofleet/deploy
./certs/make-ca.sh                       # CA флота (ca.crt — публичный, ca.key — 600) и CA устройств
vps/make-broker-cert.sh fleet.example.ru # сертификат брокера с доменом в SAN → vps/out/broker
```

`certs/out/public/ca.crt` — **публичный CA флота**: его получает release-агент при сборке
(`./gradlew :agent:app:assembleRelease -Prf.fleetCaPath=<путь к ca.crt>`, реш. 617). Ключи `certs/out/ca.key` и
`certs/out/device-ca/device-ca.key` не покидают сервер (резервная копия — офлайн).

## 4. Секреты и `.env`

```bash
umask 077
mkdir -p vps/out
for s in postgres-password jwt-secret admin-password support-password observer-password; do
  [ -s vps/out/$s ] || { openssl rand -base64 32 | tr -d '\n/+=' > vps/out/$s; echo >> vps/out/$s; }
done
chmod 600 vps/out/*
cp vps/.env.example vps/.env && chmod 600 vps/.env
nano vps/.env       # домен, пути к сертификату, DYNSEC_ADMIN_PASSWORD (openssl rand -base64 32), образ
```

Секреты — только файлы `vps/out/*` (600) и `vps/.env`; в git они не попадают (`.gitignore`). Пароль учётки бэкенда
в брокере (`vps/out/backend-mqtt-password`) и учётки сверки `backend-sync` (`vps/out/backend-sync-mqtt-password`, реш. 761) создаёт `deploy.sh` при первом запуске.

## 5. Первый деплой

```bash
echo "<токен GHCR с правом read:packages>" | docker login ghcr.io -u <пользователь> --password-stdin
vps/deploy.sh v1.0.0
```

`deploy.sh` проверяет место на диске, `.env`, секреты и сертификаты; скачивает образ бэкенда с тегом; инициализирует
DynSec (роли `device`, `backend-service`, учётка `backend`); применяет миграции; создаёт или обновляет первого
администратора (`admin`, пароль — `vps/out/admin-password`); поднимает стек (`up -d --wait`); проверяет `/health`
по HTTPS, выполняет `dynsec-sync` и smoke-вход `admin` → `/me`. При ошибке печатает команду отката.

Другие пользователи консоли — CLI бэкенда (пароль — из файла):

```bash
docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml run --rm --no-deps \
  -v "$PWD/vps/out/support-password:/run/pw:ro" backend user --login support --role support --password-file /run/pw
# наблюдатель с ресторанами: … user --login observer --role observer --password-file /run/pw --restaurants MSK-01,MSK-02
```

### Цели проверок

VPS стартует без целей проверок доступности и без отслеживаемых приложений (`RF_DESIREDSTAND=false` в
`docker-compose.vps.yml`): умолчания стенда разработки (`10.0.2.2:1844x`, `/ref`) дали бы ложные R-05 и R-07
(V-2). До регистрации агентов администратор задаёт их в Desktop-консоли: «Профили» → роль (`kitchen`, `hall`,
`assembly`) → `probes` (цели `api`, при необходимости `kds`, эталонная `ref` с `reference: true`) и `watchedApps`.
Профиль ресторана или устройства переопределяет роль.

## 6. Проверка

```bash
curl -fsS https://fleet.example.ru/health
docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml ps
# проверки брокера (mTLS, ACL, отзыв): compose и пароли VPS-профиля (V-3)
RF_COMPOSE="docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml" RF_SECRETS_DIR=vps/out \
  RF_BASE_URL=https://fleet.example.ru RF_MTLS_PORT=8883 ./test-security.sh
```

`test-backend.sh` — так же (проверки ролей — если созданы пользователи `support` и `observer` с паролями
`vps/out/support-password` и `vps/out/observer-password`, раздел 5; иначе SKIP). Локально — `vps/local-vps.sh test
backend|security`.

Снаружи открыты только 22, 443 и 8883 (`firewall.md`, «Проверка снаружи»).

## 7. Бэкап и восстановление

Сервис `pg-backup` каждый день в 03:00 делает `pg_dump -Fc` в `vps/out/backups/daily` (7 последних) и по
воскресеньям — копию в `weekly` (4 последних); файлы 600. Внеочередной бэкап и проверка восстановления:

```bash
docker compose --env-file vps/.env -f docker-compose.yml -f docker-compose.vps.yml exec pg-backup sh /pg-backup.sh --now
vps/restore-check.sh          # восстановление последнего дампа в одноразовый контейнер, сравнение числа строк
```

Восстановление на живой системе (потеря данных после дампа!): остановить бэкенд, восстановить дамп в `restofleet`
(`pg_restore --clean --if-exists` внутри контейнера postgres, с `timescaledb_pre_restore()`/`post_restore()`),
запустить бэкенд. Копию `vps/out/backups` держать и вне сервера (например, `rclone` в объектное хранилище).

## 8. Обновление и откат

Релиз — git-тег `v*`: GitHub Actions (`.github/workflows/deploy.yml`) собирает образ бэкенда, публикует его в GHCR и,
если включён деплой (переменная репозитория `RF_VPS_ENABLED=true`, секреты `VPS_HOST`, `VPS_USER`, `VPS_SSH_KEY`,
`VPS_KNOWN_HOSTS`, окружение `vps` с обязательным подтверждением), выполняет на сервере `vps/deploy.sh <тег>`.
Вручную — то же самое: `git pull && vps/deploy.sh v1.0.1`. Откат — `vps/deploy.sh <прежний тег>` (миграции Flyway
только вперёд: откат через схему не делается, при несовместимой миграции — восстановление бэкапа).

## 9. Локальная репетиция (VPS-подобный профиль)

`deploy/vps/local-vps.sh up [--with-test-tools]` — тот же `deploy.sh`, но домен `localhost`, сертификат стенда,
порты 8443 и 8883, лимиты ≤ 4 CPU / 5 ГБ (Docker Desktop даёт VM 8 ГБ), проект compose `restofleet-vps`.
`local-vps.sh status`, `local-vps.sh down [--purge]`. Нагрузка 10 000 — `tools/load/run-load.sh`.
