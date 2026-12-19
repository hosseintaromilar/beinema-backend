#!/bin/sh
set -eu

# Fail before Spring opens a database or calls Metis if an environment receives
# the other environment's settings during a deployment.
case "${BEINEMA_RUNTIME:-}" in
  production)
    case "${SPRING_DATASOURCE_URL:-}" in
      jdbc:mysql://db:3306/beinema\?*) ;;
      *) echo 'Production database target is invalid' >&2; exit 1 ;;
    esac
    [ "${PUBLIC_SITE_URL:-}" = 'https://beinema.ir' ] || { echo 'Production site URL is invalid' >&2; exit 1; }
    [ "${FRONTEND_URL:-}" = 'https://beinema.ir' ] || { echo 'Production frontend URL is invalid' >&2; exit 1; }
    [ -z "${METIS_WORKFLOW_ID_OVERRIDES:-}" ] || { echo 'Production workflow overrides must be empty' >&2; exit 1; }
    ;;
  test)
    case "${SPRING_DATASOURCE_URL:-}" in
      jdbc:mysql://db:3306/beinema_test\?*) ;;
      *) echo 'Test database target is invalid' >&2; exit 1 ;;
    esac
    [ "${PUBLIC_SITE_URL:-}" = 'https://test.beinema.ir' ] || { echo 'Test site URL is invalid' >&2; exit 1; }
    [ "${FRONTEND_URL:-}" = 'https://test.beinema.ir' ] || { echo 'Test frontend URL is invalid' >&2; exit 1; }
    [ -n "${METIS_WORKFLOW_ID_OVERRIDES:-}" ] || { echo 'Test workflow overrides are missing' >&2; exit 1; }
    ;;
  *) echo 'BEINEMA_RUNTIME must be production or test' >&2; exit 1 ;;
esac

[ -n "${SPRING_DATASOURCE_PASSWORD:-}" ] || { echo 'Database password is missing' >&2; exit 1; }
[ -n "${JWT_SECRET:-}" ] || { echo 'JWT secret is missing' >&2; exit 1; }
[ -n "${METIS_API_KEY:-}" ] || { echo 'Metis key is missing' >&2; exit 1; }

exec java -jar /app/app.jar
