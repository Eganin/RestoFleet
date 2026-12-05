-- RestoFleet, этап «диплом», ДМ2: роли и рестораны наблюдателей (реш. 612), аудит (реш. 615), подтверждение опасных
-- команд (реш. 613), групповые команды (реш. 614).

-- Роли: в К и П все пользователи — admin; support стенда получает роль support при следующем seed
ALTER TABLE users ADD CONSTRAINT users_role_check CHECK (role IN ('admin', 'support', 'observer'));

-- Рестораны наблюдателя: чужой объект для него — 404
CREATE TABLE user_restaurants (
    user_id       uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    restaurant_id uuid NOT NULL REFERENCES restaurants (id),
    PRIMARY KEY (user_id, restaurant_id)
);

-- Аудит: пишется в той же транзакции, что изменение; записи не удаляются (реш. 615). user_id пуст у неудачного входа
CREATE TABLE audit_log (
    id          uuid         PRIMARY KEY,
    ts          timestamptz  NOT NULL,
    user_id     uuid,
    login       varchar(64)  NOT NULL,
    role        varchar(16)  NOT NULL,
    action      varchar(64)  NOT NULL,
    object_type varchar(32)  NOT NULL,
    object_id   varchar(128),
    summary     varchar(500) NOT NULL,
    details     jsonb        NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX audit_log_ts_idx ON audit_log (ts DESC);
CREATE INDEX audit_log_object_idx ON audit_log (object_type, object_id);
CREATE INDEX audit_log_user_ts_idx ON audit_log (user_id, ts DESC);

-- Токены подтверждения опасных команд: в БД только SHA-256, одноразовые, TTL 120 с
CREATE TABLE command_confirmations (
    token_hash   char(64)    PRIMARY KEY,
    user_id      uuid        NOT NULL,
    target       varchar(128) NOT NULL,
    payload_hash char(64)    NOT NULL,
    expires_at   timestamptz NOT NULL,
    used_at      timestamptz
);
CREATE INDEX command_confirmations_expiry_idx ON command_confirmations (expires_at);

-- Групповые команды: строки commands на каждое устройство с group_id; cmd_id участника — <groupId>:<deviceId>
CREATE TABLE group_commands (
    id            varchar(64) PRIMARY KEY,
    restaurant_id uuid        NOT NULL REFERENCES restaurants (id),
    type          varchar(64) NOT NULL,
    params        jsonb       NOT NULL,
    roles         text[]      NOT NULL DEFAULT '{}',
    created_by    varchar(64) NOT NULL,
    created_at    timestamptz NOT NULL
);
CREATE INDEX group_commands_restaurant_idx ON group_commands (restaurant_id, created_at DESC);

ALTER TABLE commands ALTER COLUMN cmd_id TYPE varchar(160);
ALTER TABLE commands ADD COLUMN group_id varchar(64);
CREATE INDEX commands_group_idx ON commands (group_id) WHERE group_id IS NOT NULL;
