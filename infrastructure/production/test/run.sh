#!/bin/bash
# Starts the production stack from local images against its own external database, and proves what
# .scratch/release-1-domain-rules/issues/22 asks for. Removes everything it created.
#   infrastructure/production/test/run.sh <commit>      needs utp-backend:<commit> and utp-web:<commit> under "local/"
set -euo pipefail
VERSION=${1:?Usage: run.sh <commit>}
HERE=$(cd "$(dirname "$0")" && pwd); STACK=$HERE/..
WORK=$(mktemp -d); ENV_FILE=$WORK/test.env
export UTP_REGISTRY=local UTP_VERSION=$VERSION
compose() { docker compose --env-file "$ENV_FILE" -f "$STACK/compose.yml" "$@"; }
database() { docker exec -i utp-production-test-db psql -qAt -v ON_ERROR_STOP=1 -U postgres "$@"; }
finish() {
    status=$?
    [ $status = 0 ] || compose logs --tail 40 2>&1 | cut -c1-300 || true
    # KEEP=1 leaves everything running, to look at what went wrong.
    [ -z "${KEEP:-}" ] || { echo "kept: $ENV_FILE"; exit $status; }
    compose down -v --remove-orphans > /dev/null 2>&1 || true
    docker rm -fv utp-production-test-db utp-production-test-mail > /dev/null 2>&1 || true
    rm -rf "$WORK"
    exit $status
}
trap finish EXIT
step() { echo "== $*"; }

step "certificate for trackers"
"$STACK/tracker-certificate.sh" "$WORK/tls" tracker.test > /dev/null
"$STACK/tracker-certificate.sh" "$WORK/tls" tracker.test > /dev/null # A renewal, which trackers must accept too.
mkdir "$WORK/map"; echo test > "$WORK/map/mozambique.pmtiles"
mkdir "$WORK/removals"; chmod 777 "$WORK/removals"
chmod 755 "$WORK" "$WORK/map" "$WORK/tls"; chmod 644 "$WORK/tls/tracker.pem" "$WORK/map/mozambique.pmtiles"

secret() { openssl rand -hex 16; }
OWNER=$(secret) APP=$(secret) KEYCLOAK=$(secret) TRACCAR=$(secret)
cat > "$ENV_FILE" <<ENV
UTP_DOMAIN=localhost
UTP_PUBLIC_URL=https://localhost:8443
UTP_HTTPS_PORT=8443
UTP_TRACKER_PORT=5443
UTP_TLS="tls internal"
UTP_CHECK_CURL=-k
UTP_DB_URL=jdbc:postgresql://database:5432/utp
UTP_KEYCLOAK_DB_URL=jdbc:postgresql://database:5432/keycloak
UTP_TRACCAR_DB_URL=jdbc:postgresql://database:5432/traccar
UTP_DB_OWNER_PASSWORD=$OWNER
UTP_DB_APP_PASSWORD=$APP
UTP_KEYCLOAK_DB_PASSWORD=$KEYCLOAK
UTP_TRACCAR_DB_PASSWORD=$TRACCAR
UTP_KEYCLOAK_CLIENT_SECRET=$(secret)
UTP_TRACCAR_SECRET=$(secret)
UTP_TRACCAR_TOKEN=$(secret)
UTP_KEYCLOAK_ADMIN_PASSWORD=$(secret)
UTP_PLATFORM_EMAIL=first@example.com
UTP_PLATFORM_PASSWORD=$(secret)
UTP_SMTP_HOST=mail
UTP_SMTP_PORT=1025
UTP_SMTP_TLS=false
UTP_SMTP_USERNAME=utp
UTP_SMTP_PASSWORD=$(secret)
UTP_MAIL_FROM=utp@example.com
UTP_MAP_DIR=$WORK/map
UTP_TRACKER_PEM=$WORK/tls/tracker.pem
UTP_REMOVALS_DIR=$WORK/removals
ENV

step "a missing value stops the start and says which"
for name in $(grep -oE '\$\{UTP_[A-Z_]+:\?' "$STACK/compose.yml" | tr -d '${:?' | sort -u | grep -v UTP_VERSION); do
    grep -v "^$name=" "$ENV_FILE" > "$WORK/missing.env"
    if message=$(docker compose --env-file "$WORK/missing.env" -f "$STACK/compose.yml" config --quiet 2>&1); then
        echo "FAILED: starts without $name"; exit 1
    fi
    grep -q "$name is missing" <<< "$message" || { echo "FAILED: no clear message for $name: $message"; exit 1; }
done
for name in $(grep -oE '^UTP_[A-Z_]+' "$STACK/example.env"); do grep -q "^$name=" "$ENV_FILE" || { echo "FAILED: $name is not tested"; exit 1; }; done

step "with a log group, only the backend's log goes to CloudWatch"
UTP_LOG_GROUP=group UTP_LOG_REGION=region docker compose --env-file "$ENV_FILE" -f "$STACK/compose.yml" -f "$STACK/cloudwatch.yml" config --format json \
    | jq -e '.services | .backend.logging == {driver: "awslogs", options: {"awslogs-group": "group", "awslogs-region": "region",
        "awslogs-stream": "backend", mode: "non-blocking", "max-buffer-size": "4m"}}
        and all(del(.backend)[]; .logging.driver == "json-file")' > /dev/null || { echo "FAILED: the logs go elsewhere"; exit 1; }

step "our images do not run as root and hold no secret"
for image in utp-backend utp-web; do
    user=$(docker image inspect "local/$image:$VERSION" --format '{{.Config.User}}')
    [ -n "$user" ] && [ "$user" != root ] && [ "$user" != 0 ] || { echo "FAILED: $image runs as root"; exit 1; }
    ! docker image inspect "local/$image:$VERSION" --format '{{json .Config.Env}}' | grep -iE 'password|secret|token' || exit 1
done

step "an external database whose administrator is the only superuser"
compose create > /dev/null 2>&1
docker run -d --name utp-production-test-db --network utp-production_default --network-alias database \
    -e POSTGRES_PASSWORD=postgres postgis/postgis:18-3.6 > /dev/null
docker run -d --name utp-production-test-mail --network utp-production_default --network-alias mail axllent/mailpit:v1.27 > /dev/null
until docker exec utp-production-test-db pg_isready -q -h 127.0.0.1 -U postgres; do sleep 1; done
database -v owner_password="$OWNER" -v app_password="$APP" -v keycloak_password="$KEYCLOAK" -v traccar_password="$TRACCAR" < "$STACK/database.sql"

step "deploy, which also checks what is reachable"
"$STACK/deploy.sh" "$ENV_FILE" "$VERSION"

step "a tracker reports over TLS"
IMEI=350000000000001
database -d utp <<SQL
INSERT INTO organization (id, name) VALUES ('00000000-0000-0000-0000-000000000001', 'Test');
INSERT INTO tracked_entity (id, organization_id, type, name, created_at) VALUES ('00000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', 'ASSET', 'Test', now());
INSERT INTO tracking_source (id, organization_id, external_id, created_at) VALUES ('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001', '$IMEI', now());
INSERT INTO source_directory (provider, external_id, organization_id, source_id) VALUES ('traccar', '$IMEI', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000003');
INSERT INTO source_assignment (id, organization_id, source_id, entity_id, valid_during) VALUES (gen_random_uuid(), '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000002', tstzrange(now() - interval '1 day', NULL));
SQL
send() { python3 "$HERE/tracker.py" localhost 5443 "$WORK/tls/authority.pem" "$@"; }
refused() { # expected reason, then the arguments of send
    reason=$1; shift
    if send "$@" 2> "$WORK/refusal"; then echo "FAILED: accepted: $*"; exit 1; fi
    tail -1 "$WORK/refusal" | grep -qE "$reason" || { echo "FAILED: refused for another reason: $(tail -1 "$WORK/refusal")"; exit 1; }
}
refused "refused: b'.x00'" 350000000000999 -25.9 32.6
# The proxy hangs up without answering.
refused "refused: b''|reset|alert" $IMEI -25.9 32.6 plain
for attempt in $(seq 40); do sent=$(send $IMEI -25.9 32.6 2> "$WORK/refusal") && break; sleep 2; done
[ -n "${sent:-}" ] || { echo "FAILED: the registered tracker was never accepted: $(tail -1 "$WORK/refusal")"; exit 1; }
for attempt in $(seq 30); do
    row=$(database -d utp -c "SELECT extract(epoch FROM recorded_at)::bigint, round(st_y(location::geometry)::numeric, 4), round(speed_kmh), ignition FROM position ORDER BY recorded_at LIMIT 1")
    [ -n "$row" ] && break; sleep 1
done
[ "$row" = "$sent|-25.9000|36|t" ] || { echo "FAILED: UTP has '$row', sent $sent"; exit 1; }

step "a position that UTP already has is recognized when it is read again from Traccar"
reconcile_after() { # what to delete first
    database -d utp -c "$1"
    compose restart backend > /dev/null 2>&1
    for _ in $(seq 60); do
        [ "$(database -d utp -c "SELECT count(*) FROM reconciliation")" = 1 ] && break; sleep 2
    done
}
utp_has() { database -d utp -c "SELECT (SELECT count(*) FROM reconciliation), (SELECT count(*) FROM position), (SELECT count(*) FROM position_quarantine)"; }
reconcile_after "DELETE FROM reconciliation"
# Nothing in quarantine: it was recognized, not merely refused.
[ "$(utp_has)" = "1|1|0" ] || { echo "FAILED: not recognized, or never reconciled: $(utp_has)"; exit 1; }

step "a position that UTP lost is recovered from Traccar"
reconcile_after "DELETE FROM latest_position; DELETE FROM position; DELETE FROM reconciliation"
[ "$(utp_has)" = "1|1|0" ] || { echo "FAILED: not recovered: $(utp_has)"; exit 1; }

step "Traccar keeps its data in the external database, for 14 days"
[ "$(database -d traccar -c "SELECT count(*) FROM tc_positions")" -ge 1 ]
compose exec -T traccar grep -q "database.historyDays'>14<" /opt/traccar/conf/traccar.xml
compose exec -T traccar grep -q "database.registerUnknown'>false<" /opt/traccar/conf/traccar.xml

step "the backend's log is JSON and says how UTP is"
for _ in $(seq 60); do
    report=$(compose logs --no-log-prefix backend | jq -Rc 'fromjson? | select(.logger_name == "com.utp.Monitoring" and .trackers == 1)' | tail -1)
    [ -n "$report" ] && break; sleep 5
done
# Zero also proves that both certificates can be read.
jq -e '.certificateExpiring == 0 and .stuckEvents == 0 and .retentionMissed == 0 and .removalsUnsafe == 0 and (.diskFreePercent | . > 0 and . <= 100)' \
    <<< "$report" > /dev/null || { echo "FAILED: UTP reports '$report'"; exit 1; }
numbers=$(sed -nE 's/.*number = "([A-Za-z]+)".*/\1/p' "$STACK/../terraform/utp/monitoring.tf")
[ -n "$numbers" ] || { echo "FAILED: no alarm found in monitoring.tf"; exit 1; }
for number in $numbers; do
    jq -e --arg number "$number" '.[$number] | type == "number"' <<< "$report" > /dev/null || { echo "FAILED: the alarm for $number has no number"; exit 1; }
done
! compose logs --no-log-prefix backend | jq -Rr 'select(((try fromjson catch null) | type) != "object")' | grep . || { echo "FAILED: not JSON"; exit 1; }

step "UTP's database user is confined"
[ "$(database -d utp -c "SELECT count(*) FROM pg_class c JOIN pg_roles r ON r.oid = c.relowner WHERE r.rolname = 'utp_app'")" = 0 ]
[ "$(database -d utp -c "SELECT rolsuper OR rolbypassrls OR rolcreaterole FROM pg_roles WHERE rolname IN ('utp_app', 'utp_owner') ORDER BY 1 DESC LIMIT 1")" = f ]
[ "$(docker exec -e PGPASSWORD="$APP" utp-production-test-db psql -h 127.0.0.1 -U utp_app -d utp -Atc 'SELECT count(*) FROM position')" = 0 ]
docker exec -i -e PGPASSWORD="$APP" utp-production-test-db psql -qAtX -h 127.0.0.1 -U utp_app -d utp < "$STACK/check-database.sql"

step "everything starts again after the machine restarts, and its logs are limited"
for container in $(compose ps -q); do
    [ "$(docker inspect "$container" --format '{{.HostConfig.RestartPolicy.Name}} {{index .HostConfig.LogConfig.Config "max-size"}}')" = "unless-stopped 20m" ]
done
step "after a restore, what was removed is removed again before UTP opens (docs/runbooks/restore.md)"
fail() { echo "FAILED: $1"; exit 1; }
value() { sed -n "s/^$1=//p" "$ENV_FILE"; }
keycloak() { # method, path, body
    local token; token=$(curl -sf http://localhost:8090/auth/realms/master/protocol/openid-connect/token \
        -d grant_type=password -d client_id=admin-cli -d username=admin --data-urlencode "password=$(value UTP_KEYCLOAK_ADMIN_PASSWORD)" | jq -r .access_token)
    curl -sf -X "$1" "http://localhost:8090/auth/admin/realms/utp$2" -H "Authorization: Bearer $token" -H 'Content-Type: application/json' ${3:+-d "$3"}
}
sign_in() { curl -skf https://localhost:8443/auth/realms/utp/protocol/openid-connect/token -d grant_type=password -d client_id=utp-web \
    --data-urlencode 'scope=openid organization:*' -d "username=$1@example.com" -d password=secret; }
api() { # who, method, path, body
    curl -sk -w '\n%{http_code}' -X "$2" "https://localhost:8443/api/v1$3" -H "Authorization: Bearer $(sign_in "$1" | jq -r .access_token)" \
        -H "X-Organization-Id: $ORGANIZATION" -H 'Content-Type: application/json' ${4:+-d "$4"}
}
answers() { [ "$(tail -1 <<< "$2")" = "$1" ] || fail "expected $1: $2"; sed '$d' <<< "$2"; }
eventually() { # what should happen, command
    for _ in $(seq 60); do if "${@:2}"; then return; fi; sleep 2; done; fail "$1"
}
# A web app signs in with a page; a password in a request is easier here.
client=$(keycloak GET "/clients?clientId=utp-web" | jq -c '.[0] | .directAccessGrantsEnabled = true')
keycloak PUT "/clients/$(jq -r .id <<< "$client")" "$client"
keycloak POST /organizations '{"name": "Restore", "alias": "restore", "enabled": true}'
ORGANIZATION=$(keycloak GET "/organizations?search=Restore" | jq -r '.[0].id')
database -d utp -c "INSERT INTO organization (id, name) VALUES ('$ORGANIZATION', 'Restore')"
for person in admin viewer; do
    keycloak POST /users '{"username": "'$person'@example.com", "email": "'$person'@example.com", "firstName": "A", "lastName": "B", "enabled": true,
        "credentials": [{"type": "password", "value": "secret"}]}'
    id=$(keycloak GET "/users?username=$person@example.com&exact=true" | jq -r '.[0].id')
    keycloak POST "/organizations/$ORGANIZATION/members" "$id"
    database -d utp -c "INSERT INTO member (organization_id, user_id, role, all_entities) VALUES ('$ORGANIZATION', '$id', upper('$person'), true)"
done
VIEWER=$id IMEI=350000000000002
entity=$(answers 201 "$(api admin POST /entities '{"name": "Restore"}')" | jq -r .id)
source=$(answers 201 "$(api admin POST /sources "{\"externalId\": \"$IMEI\"}")" | jq -r .id)
answers 201 "$(api admin POST "/sources/$source/assignments" "{\"entityId\": \"$entity\", \"from\": \"2026-01-01T00:00:00Z\"}")" > /dev/null
accepted() { sent=$(send $IMEI -25.9 32.6 2> "$WORK/refusal"); }
eventually "the tracker was never accepted" accepted; erased=$sent; sleep 2
eventually "the tracker was never accepted" accepted; kept=$sent
in_utp() { database -d utp -c "SELECT string_agg(extract(epoch FROM recorded_at)::bigint::text, ',' ORDER BY recorded_at) FROM position WHERE entity_id = '$entity'"; }
in_traccar() { database -d traccar -c "SELECT string_agg(extract(epoch FROM p.fixtime)::bigint::text, ',' ORDER BY p.fixtime) FROM tc_positions p JOIN tc_devices d ON d.id = p.deviceid WHERE d.uniqueid = '$IMEI'"; }
utp_is() { [ "$(in_utp)" = "$1" ]; }
traccar_is() { [ "$(in_traccar)" = "$1" ]; }
eventually "the positions did not arrive" utp_is "$erased,$kept"; eventually "Traccar did not keep the positions" traccar_is "$erased,$kept"
# One that Traccar has and could not forward before the backup.
database -d utp -c "DELETE FROM latest_position WHERE entity_id = '$entity'; DELETE FROM position WHERE entity_id = '$entity' AND recorded_at = to_timestamp($kept)"
for name in utp keycloak traccar; do docker exec utp-production-test-db pg_dump -U postgres -Fc -f "/tmp/$name.dump" "$name"; done
members() { keycloak GET "/organizations/$ORGANIZATION/members" | jq -r '[.[].username] | sort | join(",")'; }

answers 204 "$(api admin DELETE "/members/$VIEWER")" > /dev/null
moment() { python3 -c "import datetime, sys; print(datetime.datetime.fromtimestamp(int(sys.argv[1]), datetime.timezone.utc).isoformat())" "$1"; }
answers 202 "$(api admin POST "/entities/$entity/erasure" "{\"to\": \"$(moment $((erased + 1)))\"}")" > /dev/null
eventually "Traccar was not erased" traccar_is "$kept"
[ "$(members)" = admin@example.com ] || fail "the member is still in Keycloak"

compose stop backend keycloak traccar 2> /dev/null
for name in utp keycloak traccar; do
    owner=$name; [ $name != utp ] || owner=utp_owner
    database -c "ALTER DATABASE $name RENAME TO ${name}_lost" -c "CREATE DATABASE $name OWNER $owner"
    docker exec utp-production-test-db pg_restore -U postgres --exit-on-error -d "$name" "/tmp/$name.dump"
done
[ "$(in_utp)" = "$erased" ] && traccar_is "$erased,$kept" || fail "the restored databases are not from before"
# Without Keycloak it cannot finish, so it must not open.
compose up -d --no-deps backend 2> /dev/null
closed() { [ -n "$(compose logs --since 5m backend 2>&1 | grep "UTP stays closed")" ]; }
eventually "the restore was not noticed" closed; sleep 5
[ "$(curl -sk -o /dev/null -w '%{http_code}' https://localhost:8443/api/v1/me)" = 502 ] || fail "UTP answers before the removals were done again"
"$STACK/deploy.sh" "$ENV_FILE" "$VERSION"
[ "$(members)" = admin@example.com ] || fail "the member is back in Keycloak"
answers 403 "$(api viewer GET /entities)" > /dev/null
answers 200 "$(api admin GET /entities)" > /dev/null
# What the runbook says for an organization without an administrator. Without the first line it would find nobody.
promoted=$(docker exec -e PGPASSWORD="$OWNER" utp-production-test-db psql -h 127.0.0.1 -U utp_owner -d utp -AtX \
    -c "SELECT set_config('app.tenant_id', '$ORGANIZATION', false)" -c "UPDATE member SET role = 'ADMIN', all_entities = true WHERE invited_until IS NULL")
[ "$(tail -1 <<< "$promoted")" = "UPDATE 1" ] || fail "the runbook cannot make an administrator: $promoted"
[[ "$(in_utp)" != *$erased* ]] || fail "the erased position is back"
eventually "the position that Traccar has was not recovered: $(in_utp)" utp_is "$kept"
eventually "the erased position stays in Traccar" traccar_is "$kept"

step "no coordinates, tokens or email addresses are logged"
# The address of someone who mistypes a password too.
curl -s -d 'grant_type=password&client_id=admin-cli&username=mistyped@example.com&password=x' \
    http://localhost:8090/auth/realms/master/protocol/openid-connect/token | grep -q invalid_grant || { echo "FAILED: no failed sign-in"; exit 1; }
secrets=$(sed -nE 's/^UTP_[A-Z_]*(PASSWORD|SECRET|TOKEN)=//p' "$ENV_FILE")
! compose logs 2>&1 | grep -E -- "-25\.9|longitude|eyJ[A-Za-z0-9_-]{10}|[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[a-z]{2,}\b" \
    || { echo "FAILED: private data in the logs"; exit 1; }
! compose logs 2>&1 | grep -F -- "$secrets" || { echo "FAILED: a secret in the logs"; exit 1; }

step "the previous version can be started again"
docker tag "local/utp-backend:$VERSION" "local/utp-backend:previous"; docker tag "local/utp-web:$VERSION" "local/utp-web:previous"
"$STACK/deploy.sh" "$ENV_FILE" previous
docker rmi local/utp-backend:previous local/utp-web:previous > /dev/null
step "passed"
