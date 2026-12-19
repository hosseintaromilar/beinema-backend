#!/usr/bin/env python3
"""Read-only production/test audit. Prints checks, never secret values."""

import json
from pathlib import Path
import subprocess
import sys
import urllib.request


NAMES = (
    "beinema-api-1", "beinema-db-1", "beinema-web-1", "beinema-admin-1",
    "beinema-test-api-1", "beinema-test-db-1", "beinema-test-web-1",
    "beinema-test-admin-1", "beinema-test-mail-1", "beinema-caddy-1",
)
objects = {
    item["Name"].lstrip("/"): item
    for item in json.loads(subprocess.check_output(["docker", "inspect", *NAMES]))
}
failed = []
skip_http = "--structural-only" in sys.argv


def check(label, condition):
    print(("OK" if condition else "FAIL") + " " + label)
    if not condition:
        failed.append(label)


def networks(name):
    return set(objects[name]["NetworkSettings"]["Networks"])


def env(name):
    return dict(entry.split("=", 1) for entry in objects[name]["Config"]["Env"] if "=" in entry)


for name in ("beinema-api-1", "beinema-db-1", "beinema-web-1", "beinema-admin-1"):
    check(name + " network", networks(name) == {"beinema_default"})
for name in ("beinema-test-api-1", "beinema-test-db-1", "beinema-test-mail-1"):
    check(name + " network", networks(name) == {"beinema-test_default"})
for name in ("beinema-test-web-1", "beinema-test-admin-1"):
    check(name + " network", networks(name) == {"beinema-test_default", "beinema-edge"})
check("Caddy edge only", networks("beinema-caddy-1") == {"beinema_default", "beinema-edge"})

prod = env("beinema-api-1")
test = env("beinema-test-api-1")
check("production database URL", "jdbc:mysql://db:3306/beinema?" in prod.get("SPRING_DATASOURCE_URL", ""))
check("test database URL", "jdbc:mysql://db:3306/beinema_test?" in test.get("SPRING_DATASOURCE_URL", ""))
for key in ("SPRING_DATASOURCE_PASSWORD", "JWT_SECRET", "METIS_API_KEY"):
    check(key + " distinct", bool(prod.get(key)) and bool(test.get(key)) and prod[key] != test[key])
check("production site URL", prod.get("PUBLIC_SITE_URL") == "https://beinema.ir")
check("test site URL", test.get("PUBLIC_SITE_URL") == "https://test.beinema.ir")
check("production runtime marker", prod.get("BEINEMA_RUNTIME") == "production")
check("test runtime marker", test.get("BEINEMA_RUNTIME") == "test")
check("test workflow overrides set", bool(test.get("METIS_WORKFLOW_ID_OVERRIDES")))
check("production workflow overrides absent", not prod.get("METIS_WORKFLOW_ID_OVERRIDES"))
try:
    mappings = [pair.strip().split(":") for pair in test["METIS_WORKFLOW_ID_OVERRIDES"].split(",")]
    source_ids = {pair[0] for pair in mappings}
    target_ids = {pair[1] for pair in mappings}
    valid_mappings = all(len(pair) == 2 and pair[0] and pair[1] for pair in mappings)
except (KeyError, IndexError):
    source_ids, target_ids, valid_mappings = set(), set(), False
check("test workflow mapping format", valid_mappings)
check("test workflow targets distinct from production IDs", valid_mappings and not source_ids.intersection(target_ids))
metis_defaults = {
    "METIS_GUIDE_BOT_ID": "aaae50b5-17aa-4738-99ab-84849a31563d",
    "METIS_INSIGHT_BOT_ID": "f2991e55-f5b2-4d50-a0c6-8744205d046d",
}
for key, default in metis_defaults.items():
    check(key + " distinct", bool(test.get(key)) and prod.get(key, default) != test[key])
check("test admin uses test API", env("beinema-test-admin-1").get("BACKEND_URL") == "http://api:8080")
check("production admin uses production API", env("beinema-admin-1").get("BACKEND_URL") == "http://api:8080")

def mounts(name):
    return {entry["Destination"]: entry.get("Source") for entry in objects[name]["Mounts"]}

check("database volumes distinct", mounts("beinema-db-1").get("/var/lib/mysql") != mounts("beinema-test-db-1").get("/var/lib/mysql"))
check("upload paths distinct", mounts("beinema-api-1").get("/app/uploads") != mounts("beinema-test-api-1").get("/app/uploads"))

# Check the next deployment's Compose files as well as today's running containers.
def compose(*args):
    return json.loads(subprocess.check_output(
        ["docker", "compose", *args, "config", "--format", "json"], cwd="/opt/beinema"
    ))


prod_compose = compose("-f", "docker-compose.yml")
test_compose = compose("--env-file", ".env.test", "-f", "docker-compose.test.yml", "-p", "beinema-test")
for name in ("api", "db", "web", "admin"):
    check("production Compose " + name + " network", set(prod_compose["services"][name].get("networks", [])) == {"default"})
for name in ("api", "db", "mail"):
    check("test Compose " + name + " network", set(test_compose["services"][name].get("networks", [])) == {"default"})
for name in ("web", "admin"):
    check("test Compose " + name + " networks", set(test_compose["services"][name].get("networks", [])) == {"default", "edge"})
check("production Compose Caddy networks", set(prod_compose["services"]["caddy"].get("networks", [])) == {"default", "edge"})
for label, config, expected in (
    ("production", prod_compose, "production"), ("test", test_compose, "test")
):
    check(label + " Compose runtime marker", config["services"]["api"]["environment"].get("BEINEMA_RUNTIME") == expected)
    suffix = ":latest" if expected == "production" else ":test"
    for service in ("api", "web", "admin"):
        check(label + " Compose " + service + " image", config["services"][service]["image"].endswith(suffix))

caddyfile = Path("/opt/beinema/Caddyfile").read_text(encoding="utf-8")
for target in ("beinema-web-1:80", "beinema-admin-1:80", "beinema-test-web:80", "beinema-test-admin:80"):
    check("Caddy route " + target, "reverse_proxy " + target in caddyfile)
for target, name, network in (
    ("beinema-web-1", "beinema-web-1", "beinema_default"),
    ("beinema-admin-1", "beinema-admin-1", "beinema_default"),
    ("beinema-test-web", "beinema-test-web-1", "beinema-edge"),
    ("beinema-test-admin", "beinema-test-admin-1", "beinema-edge"),
):
    resolved = subprocess.check_output(
        ["docker", "exec", "beinema-caddy-1", "getent", "hosts", target], text=True
    ).split()[0]
    actual = objects[name]["NetworkSettings"]["Networks"][network]["IPAddress"]
    check("Caddy DNS " + target, resolved == actual)

if not skip_http:
    for host in ("admin.beinema.ir", "admin.test.beinema.ir", "beinema.ir", "test.beinema.ir"):
        try:
            with urllib.request.urlopen("https://" + host + "/api/auth/google/config", timeout=8) as response:
                check(host + " API reachable", response.status == 200 and "enabled" in json.load(response))
        except Exception as exc:
            check(host + " API reachable", False)
            print("  " + type(exc).__name__)

sys.exit(1 if failed else 0)
