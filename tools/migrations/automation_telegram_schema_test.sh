#!/usr/bin/env bash
set -euo pipefail

repo_root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
db_name="cct_schema_${BASHPID:-$$}"
createdb -- "$db_name"
trap 'dropdb --if-exists -- "$db_name"' EXIT

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
CREATE SCHEMA automation;
CREATE TABLE automation.clinic_channel_settings (clinic_id uuid PRIMARY KEY);
SQL
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" \
  --file="$repo_root/clinerya-app/src/main/resources/db/migration/V20261215_1000__automation_telegram_channel.sql"
psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" \
  --file="$repo_root/clinerya-app/src/main/resources/db/migration/V20261215_1100__automation_telegram_links.sql"

psql -X -v ON_ERROR_STOP=1 --dbname="$db_name" <<'SQL'
DO $$
DECLARE
    cols text[];
BEGIN
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO cols
      FROM information_schema.columns WHERE table_schema='automation' AND table_name='clinic_telegram_settings';
    IF cols IS DISTINCT FROM ARRAY['clinic_id','bot_token_enc','bot_username','webhook_key','webhook_secret_enc',
      'webhook_registered_at','verified_at','webhook_verified_at','updated_at'] THEN
      RAISE EXCEPTION 'Columnas inesperadas en clinic_telegram_settings: %', cols;
    END IF;
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO cols
      FROM information_schema.columns WHERE table_schema='automation' AND table_name='telegram_links';
    IF cols IS DISTINCT FROM ARRAY['clinic_id','chat_id','phone','linked_at'] THEN
      RAISE EXCEPTION 'Columnas inesperadas en telegram_links: %', cols;
    END IF;
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO cols
      FROM information_schema.columns WHERE table_schema='automation' AND table_name='contact_channels';
    IF cols IS DISTINCT FROM ARRAY['clinic_id','phone','channel','updated_at'] THEN
      RAISE EXCEPTION 'Columnas inesperadas en contact_channels: %', cols;
    END IF;
    SELECT array_agg(column_name::text ORDER BY ordinal_position) INTO cols
      FROM information_schema.columns WHERE table_schema='automation' AND table_name='telegram_callback_options';
    IF cols IS DISTINCT FROM ARRAY['clinic_id','chat_id','callback_data','option_id','created_at'] THEN
      RAISE EXCEPTION 'Columnas inesperadas en telegram_callback_options: %', cols;
    END IF;
END;
$$;
SQL
printf 'PASS: esquema de Telegram, vínculos y canal preferido validado.\n'
