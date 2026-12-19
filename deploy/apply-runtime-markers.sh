#!/bin/sh
set -eu
cd /opt/beinema
test -s docker-compose.yml.runtime
test -s docker-compose.test.yml.runtime
docker compose -f docker-compose.yml.runtime config >/dev/null
docker compose --env-file .env.test -f docker-compose.test.yml.runtime -p beinema-test config >/dev/null
stamp=$(date +%Y%m%d-%H%M%S)
cp docker-compose.yml "docker-compose.yml.before-runtime-$stamp"
cp docker-compose.test.yml "docker-compose.test.yml.before-runtime-$stamp"
mv docker-compose.yml.runtime docker-compose.yml
mv docker-compose.test.yml.runtime docker-compose.test.yml
docker compose up -d --no-deps api
docker compose --env-file .env.test -f docker-compose.test.yml -p beinema-test up -d --no-deps api
echo 'Runtime markers applied to both APIs.'
