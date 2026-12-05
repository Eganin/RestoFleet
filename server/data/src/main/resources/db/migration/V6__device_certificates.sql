-- RestoFleet, этап «диплом», ДМ3: сертификаты устройств для mTLS (FR-BE-03, реш. 616). PEM не хранится — только
-- серийный номер и сроки; замена (продление) и отзыв (вывод устройства) — отметки времени.
CREATE TABLE device_certificates (
    serial      varchar(40)  PRIMARY KEY,
    device_id   varchar(64)  NOT NULL REFERENCES devices (id),
    issued_at   timestamptz  NOT NULL,
    not_after   timestamptz  NOT NULL,
    replaced_at timestamptz,
    revoked_at  timestamptz
);
CREATE INDEX device_certificates_device_idx ON device_certificates (device_id, issued_at DESC);
