#!/bin/sh
set -eu
cd /opt/beinema
docker run --rm -v /opt/beinema/Caddyfile.test-new:/etc/caddy/Caddyfile:ro caddy:2 caddy validate --config /etc/caddy/Caddyfile
cp Caddyfile "Caddyfile.before-test-$(date -u +%Y%m%d%H%M%S)"
mv Caddyfile.test-new Caddyfile
# The file is bind-mounted. Recreate Caddy so it picks up the new inode.
if ! docker compose up -d --no-deps --force-recreate caddy; then
  echo 'Caddy reload failed. Restore the newest Caddyfile.before-test-* backup.' >&2
  exit 1
fi
echo 'Test host routing active.'
