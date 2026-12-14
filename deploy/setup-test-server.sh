#!/bin/sh
set -eu
cd /opt/beinema
umask 077

if [ ! -f .env.test ]; then
  printf 'TEST_DB_PASSWORD=%s\nTEST_DB_ROOT_PASSWORD=%s\n' \
    "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" > .env.test
fi

if [ ! -f api.test.env ]; then
  metis_key=$(sed -n 's/^METIS_API_KEY=//p' api.env | head -n 1)
  admin_phones=$(sed -n 's/^BEINEMA_ADMIN_PHONES=//p' api.env | head -n 1)
  [ -n "$metis_key" ] || { echo 'METIS_API_KEY missing in production env' >&2; exit 1; }
  {
    printf 'JWT_SECRET=%s\n' "$(openssl rand -hex 48)"
    printf 'METIS_API_KEY=%s\n' "$metis_key"
    printf 'BEINEMA_ADMIN_PHONES=%s\n' "$admin_phones"
    printf 'BEINEMA_BRAIN_MODE=orchestrated\n'
    printf 'PUBLIC_SITE_URL=https://test.beinema.ir\n'
    printf 'FRONTEND_URL=https://test.beinema.ir\n'
    printf 'BEINEMA_BLOG_DAILY_ENABLED=false\n'
    printf 'BEINEMA_SMS_LOGIN=false\n'
    printf 'MAIL_USERNAME=\nMAIL_PASSWORD=\nMAIL_FROM=\nMAIL_INBOUND_DIR=\nSUPPORT_NOTIFY_EMAIL=\n'
  } > api.test.env
fi

mkdir -p test-uploads
chmod 600 .env.test api.test.env
echo 'Test environment secrets prepared; production files unchanged.'
