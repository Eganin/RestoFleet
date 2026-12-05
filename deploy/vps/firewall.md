# Firewall VPS RestoFleet

Наружу открыты только три порта (разд. 4.6 `docs/stages/3-diploma.md`):

| Порт | Что | Кому |
|---|---|---|
| 22/tcp | SSH | только администратору (по возможности — с его IP), вход по ключу |
| 443/tcp | HTTPS: REST API, WebSocket консоли, `/health` (nginx) | консоли, агенты (регистрация, продление сертификата) |
| 8883/tcp | MQTT поверх TLS с клиентским сертификатом (mTLS-листенер брокера 8884) | агенты |

Postgres, бэкенд (8080), парольный листенер брокера (8883 внутри сети compose), toxiproxy и DynSec-админка наружу
не публикуются: `docker-compose.vps.yml` убирает их порты (`!reset`, `!override`).

## ufw

```bash
sudo ufw default deny incoming
sudo ufw default allow outgoing
sudo ufw limit 22/tcp                 # или: sudo ufw allow from <IP администратора> to any port 22 proto tcp
sudo ufw allow 443/tcp
sudo ufw allow 8883/tcp
sudo ufw enable
sudo ufw status verbose
```

`ufw limit` ограничивает частоту новых SSH-подключений (6 за 30 с с одного адреса). В `/etc/ssh/sshd_config`:
`PasswordAuthentication no`, `PermitRootLogin prohibit-password`.

## Docker обходит ufw

Порты, опубликованные Docker (`ports:` в compose), попадают в цепочки iptables `DOCKER` раньше правил ufw: **правило
ufw `deny` их не закрывает**. Поэтому:

1. Публикуется только нужное — в VPS-профиле это 443 и 8883 (проверка: `docker compose … ps` и
   `sudo ss -tlnp | grep docker-proxy`). Ничего не публиковать на `0.0.0.0` «на время отладки».
2. Дополнительный рубеж — цепочка `DOCKER-USER` (её Docker не перезаписывает): трафик извне в контейнеры — только
   на 443 и 8883, остальное отбрасывается. Интерфейс внешней сети — `eth0` (проверить `ip route | grep default`):

```bash
sudo iptables -I DOCKER-USER -i eth0 -m conntrack --ctstate RELATED,ESTABLISHED -j RETURN
sudo iptables -I DOCKER-USER 2 -i eth0 -p tcp -m conntrack --ctorigdstport 443 --ctdir ORIGINAL -j RETURN
sudo iptables -I DOCKER-USER 3 -i eth0 -p tcp -m conntrack --ctorigdstport 8883 --ctdir ORIGINAL -j RETURN
sudo iptables -I DOCKER-USER 4 -i eth0 -j DROP
sudo apt-get install -y iptables-persistent && sudo netfilter-persistent save
```

`--ctorigdstport` сравнивает порт, на который пришёл клиент (до DNAT Docker), — поэтому правило работает и для
`8883 → 8884` брокера.

## Проверка снаружи

С другой машины: `nmap -Pn -p 22,443,1883,5432,8080,8883,8884 <домен>` — открыты только 22, 443, 8883.
