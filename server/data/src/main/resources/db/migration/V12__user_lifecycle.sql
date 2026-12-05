-- Этап Д, ДМ18 (RV-1, RV-2; реш. 767): блокировка пользователя (CLI user-disable) и «эпоха сессий» — access-токены,
-- выпущенные раньше sessions_valid_after, не действуют (смена пароля или роли, блокировка).
ALTER TABLE users ADD COLUMN disabled_at timestamptz;
ALTER TABLE users ADD COLUMN sessions_valid_after timestamptz;
