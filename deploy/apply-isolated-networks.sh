#!/bin/sh
set -eu
cd /opt/beinema

# The two candidate files are uploaded separately. Never copy env files here.
test -s docker-compose.yml.isolated
test -s docker-compose.test.yml.isolated
docker compose -f docker-compose.yml.isolated config >/dev/null
docker compose --env-file .env.test -f docker-compose.test.yml.isolated -p beinema-test config >/dev/null

stamp=$(date +%Y%m%d-%H%M%S)
cp docker-compose.yml "docker-compose.yml.before-isolation-$stamp"
cp docker-compose.test.yml "docker-compose.test.yml.before-isolation-$stamp"
mv docker-compose.yml.isolated docker-compose.yml
mv docker-compose.test.yml.isolated docker-compose.test.yml

# Caddy is the only container allowed on both the live network and the edge.
docker compose up -d --no-deps caddy
docker compose --env-file .env.test -f docker-compose.test.yml -p beinema-test up -d --no-deps web admin
docker compose restart caddy >/dev/null

for container in beinema-api-1 beinema-db-1 beinema-admin-1 beinema-web-1; do
  docker inspect -f '{{range $name, $network := .NetworkSettings.Networks}}{{println $name}}{{end}}' "$container" | grep -qx beinema_default
done
for container in beinema-test-api-1 beinema-test-db-1 beinema-test-mail-1; do
  docker inspect -f '{{range $name, $network := .NetworkSettings.Networks}}{{println $name}}{{end}}' "$container" | grep -qx beinema-test_default
done
for container in beinema-test-web-1 beinema-test-admin-1; do
  networks=$(docker inspect -f '{{range $name, $network := .NetworkSettings.Networks}}{{println $name}}{{end}}' "$container")
  printf '%s\n' "$networks" | grep -qx beinema-test_default
  printf '%s\n' "$networks" | grep -qx beinema-edge
  if printf '%s\n' "$networks" | grep -qx beinema_default; then
    echo "Isolation failed: $container still reaches the production network" >&2
    exit 1
  fi
done

echo 'Network isolation verified.'
