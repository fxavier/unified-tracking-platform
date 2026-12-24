#!/bin/sh
# Proves that only HTTPS and the encrypted tracker port are reachable, and none of the private parts.
#   infrastructure/production/check.sh <env file>
set -eu
ENV_FILE=$(realpath "$1")
value() { sed -n "s/^$1=//p" "$ENV_FILE" | tail -1; }
HTTPS=$(value UTP_HTTPS_PORT); HTTPS=${HTTPS:-443}
TRACKERS=$(value UTP_TRACKER_PORT); TRACKERS=${TRACKERS:-5027}
UTP_PUBLIC_URL=$(value UTP_PUBLIC_URL)
fail() { echo "FAILED: $1" >&2; exit 1; }

open=$(docker ps --filter label=com.docker.compose.project=utp-production --format '{{.Ports}}' | tr ',' '\n' \
    | grep -- '->' | grep -v '127\.0\.0\.1:' | sed 's/.*:\([0-9]*\)->.*/\1/' | sort -un | tr '\n' ' ')
expected=$(printf '%s\n' "$HTTPS" "$TRACKERS" | sort -un | tr '\n' ' ')
[ "$open" = "$expected" ] || fail "reachable ports are $open, not $expected"

status() { curl -s $(value UTP_CHECK_CURL) -o /dev/null -m 20 -w '%{http_code}' "$@"; }
[ "$(status "$UTP_PUBLIC_URL/")" = 200 ] || fail "the web app does not answer"
[ "$(status "$UTP_PUBLIC_URL/actuator/health")" = 200 ] || fail "the backend is not healthy"
[ "$(status "$UTP_PUBLIC_URL/auth/realms/utp")" = 200 ] || fail "Keycloak does not answer"
[ "$(status "$UTP_PUBLIC_URL/api/v1/me")" = 401 ] || fail "the API answers without a sign-in"
for path in /auth/admin/ /auth/admin/master/console/ /auth/realms/master /auth/realms/master/account \
        /auth/%61dmin/ /auth//admin/ /auth/x/../admin/ /internal/ingest/traccar /internal /actuator /actuator/env /actuator/metrics; do
    [ "$(status --path-as-is "$UTP_PUBLIC_URL$path")" = 404 ] || fail "$path is reachable"
done
[ "$(status -X POST -H 'X-Traccar-Secret: x' "$UTP_PUBLIC_URL/internal/ingest/traccar")" = 404 ] || fail "/internal accepts requests"
echo "Only HTTPS ($HTTPS) and trackers ($TRACKERS) are reachable, and the private parts are not."
