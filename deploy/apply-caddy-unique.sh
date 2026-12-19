#!/bin/sh
set -eu
cd /opt/beinema
test -s Caddyfile.unique
stamp=$(date +%Y%m%d-%H%M%S)
backup="Caddyfile.before-unique-$stamp"
cp Caddyfile "$backup"
cp Caddyfile.unique Caddyfile
if ! docker exec beinema-caddy-1 caddy validate --config /etc/caddy/Caddyfile >/dev/null; then
  cp "$backup" Caddyfile
  echo 'Caddy validation failed; restored previous configuration' >&2
  exit 1
fi
if ! docker exec beinema-caddy-1 caddy reload --config /etc/caddy/Caddyfile >/dev/null; then
  cp "$backup" Caddyfile
  docker exec beinema-caddy-1 caddy reload --config /etc/caddy/Caddyfile >/dev/null || true
  echo 'Caddy reload failed; restored previous configuration' >&2
  exit 1
fi
echo 'Caddy production routes now use unique container names.'
