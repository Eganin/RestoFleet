-- RestoFleet, этап «диплом», ДМ4: рабочие часы ресторанов (реш. 620), профили параметров (реш. 618), переопределения
-- правил (реш. 619), версии приложений устройств (R-11), момент появления непустой delta (R-12).
ALTER TABLE restaurants ADD COLUMN work_hours jsonb;

-- Слои профиля: global (ref = '-'), restaurant (id), role (kitchen…), device (id). document — частичный desired,
-- явный null удаляет ключ нижнего слоя
CREATE TABLE param_profiles (
    scope      varchar(16) NOT NULL CHECK (scope IN ('global', 'restaurant', 'role', 'device')),
    ref        varchar(64) NOT NULL,
    document   jsonb       NOT NULL,
    version    bigint      NOT NULL,
    updated_at timestamptz NOT NULL,
    updated_by varchar(64) NOT NULL,
    PRIMARY KEY (scope, ref)
);

-- Переопределения правил: приоритет «ресторан > роль > глобально > умолчание каталога»
CREATE TABLE alert_rules (
    id              uuid        PRIMARY KEY,
    rule_id         varchar(8)  NOT NULL,
    scope           varchar(16) NOT NULL CHECK (scope IN ('global', 'restaurant', 'role')),
    ref             varchar(64) NOT NULL,
    enabled         boolean     NOT NULL,
    params          jsonb       NOT NULL DEFAULT '{}'::jsonb,
    duration_sec    integer     NOT NULL DEFAULT 0 CHECK (duration_sec >= 0),
    work_hours_only boolean     NOT NULL DEFAULT false,
    version         bigint      NOT NULL,
    updated_at      timestamptz NOT NULL,
    updated_by      varchar(64) NOT NULL,
    UNIQUE (rule_id, scope, ref)
);

-- Версии приложений устройства (R-11, FR-CN-04): из телеметрии apps и package_changed
CREATE TABLE device_apps (
    device_id    varchar(64)  NOT NULL REFERENCES devices (id),
    pkg          varchar(255) NOT NULL,
    version_code bigint       NOT NULL,
    version_name varchar(100),
    updated_at   timestamptz  NOT NULL,
    PRIMARY KEY (device_id, pkg)
);
CREATE INDEX device_apps_pkg_idx ON device_apps (pkg, version_code);

-- R-12: с какого момента delta тени не пуста (NULL — пуста)
ALTER TABLE shadows ADD COLUMN delta_since timestamptz;
