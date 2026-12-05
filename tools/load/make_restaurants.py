"""Рестораны нагрузочного стенда (ДМ13.2): на VPS-профиле нет seed, а регистрация симулятора раскладывает устройства
по существующим ресторанам. Создаёт LOAD-001…LOAD-NNN через REST (`POST /api/v1/restaurants`) под admin; уже
существующие коды пропускает. Пароль admin — из файла (не argv), токен в вывод не попадает.

Запуск: python3 -I tools/load/make_restaurants.py <N> [--base https://localhost:8443] [--ca deploy/certs/out/public/ca.crt]
        [--password-file deploy/vps/out/admin-password]
"""
import argparse
import json
import ssl
import urllib.error
import urllib.request


def call(base, ctx, method, path, body=None, token=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(base + path, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(request, context=ctx, timeout=30) as response:
            return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        return error.code, None


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("count", type=int)
    parser.add_argument("--base", default="https://localhost:8443")
    parser.add_argument("--ca", default="deploy/certs/out/public/ca.crt")
    parser.add_argument("--password-file", default="deploy/vps/out/admin-password")
    args = parser.parse_args(argv)
    ctx = ssl.create_default_context(cafile=args.ca)
    with open(args.password_file) as handle:
        password = handle.read().strip()
    status, tokens = call(args.base, ctx, "POST", "/api/v1/auth/login", {"login": "admin", "password": password})
    if status != 200 or not tokens:
        raise SystemExit(f"вход admin: HTTP {status}")
    token = tokens["accessToken"]
    _, existing = call(args.base, ctx, "GET", "/api/v1/restaurants", token=token)
    items = existing.get("items", existing) if isinstance(existing, dict) else (existing or [])
    known = {r.get("code") for r in items if isinstance(r, dict)}
    created = 0
    for i in range(1, args.count + 1):
        code = f"LOAD-{i:03d}"
        if code in known:
            continue
        body = {"code": code, "name": f"Нагрузка {i:03d}", "city": "Москва", "timezone": "Europe/Moscow"}
        status, _ = call(args.base, ctx, "POST", "/api/v1/restaurants", body, token)
        if status != 201:
            raise SystemExit(f"POST /restaurants {code}: HTTP {status}")
        created += 1
    print(f"рестораны: создано {created}, уже было {len(known & {f'LOAD-{i:03d}' for i in range(1, args.count + 1)})}")


if __name__ == "__main__":
    main()
