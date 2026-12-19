#!/bin/sh
set -eu
cd /opt/beinema
umask 077

if [ ! -f .env.test ]; then
  printf 'TEST_DB_PASSWORD=%s\nTEST_DB_ROOT_PASSWORD=%s\n' \
    "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" > .env.test
fi

if [ ! -f api.test.env ]; then
  {
    printf 'JWT_SECRET=%s\n' "$(openssl rand -hex 48)"
    printf 'METIS_API_KEY=\n'
    printf 'BEINEMA_ADMIN_PHONES=\n'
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
echo 'Test environment secrets prepared. Set the independent test Metis key and admin accounts before starting the API.'
