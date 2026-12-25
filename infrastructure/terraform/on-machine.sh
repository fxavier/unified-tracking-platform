#!/bin/bash
# Runs on the machine, as root. deploy.sh downloads it with the rest of infrastructure/ at the commit being deployed.
#   on-machine.sh <settings parameter> <commit>
set -euo pipefail
umask 077
SETTINGS=$1 COMMIT=$2
PRODUCTION=$(cd "$(dirname "$0")/../production" && pwd)
ETC=/etc/utp; ENV_FILE=$ETC/production.env
export PATH=$PATH:/snap/bin
AWS_DEFAULT_REGION=$(TOKEN=$(curl -sfX PUT http://169.254.169.254/latest/api/token -H 'X-aws-ec2-metadata-token-ttl-seconds: 60') \
    && curl -sf http://169.254.169.254/latest/meta-data/placement/region -H "X-aws-ec2-metadata-token: $TOKEN")
export AWS_DEFAULT_REGION
mkdir -p "$ETC/map"

settings=$(aws ssm get-parameter --name "$SETTINGS" --query Parameter.Value --output text)
setting() { jq -er ".$1" <<< "$settings"; }
secret() { aws secretsmanager get-secret-value --secret-id "$(setting "$1")" --query SecretString --output text; }
stack=$(secret stack_secret)
password() { jq -er ".$1" <<< "$stack"; }

# After a restore UTP uses another database than Terraform knows (docs/runbooks/restore.md). Never go back to the old one unnoticed.
present=$(sed -nE 's|^UTP_DB_URL=jdbc:postgresql://([^:/?]+).*|\1|p' "$ENV_FILE" 2> /dev/null || true)
if [ -n "$present" ] && [ "$present" != "$(setting database)" ]; then
    echo "UTP uses the database $present, but $SETTINGS names $(setting database). Nothing was changed. Follow \"After a restore on AWS\" in docs/runbooks/restore.md." >&2
    exit 1
fi

curl -sf "https://truststore.pki.rds.amazonaws.com/$AWS_DEFAULT_REGION/$AWS_DEFAULT_REGION-bundle.pem" -o "$ETC/database-ca.pem"
secret certificate_secret > "$ETC/tracker.pem"
chown 99 "$ETC/tracker.pem" # The proxy's user.
aws s3 sync --only-show-errors "s3://$(setting map_bucket)" "$ETC/map"
# The list of removals (ADR-0022). What a lost machine had comes back before UTP starts, and each new entry leaves within a
# minute. User 1000 is the backend, which notices by the file "copied" when that stops.
REMOVALS=/var/lib/utp/removals; removals_bucket=$(setting removals_bucket)
mkdir -p "$REMOVALS"
aws s3 sync --only-show-errors "s3://$removals_bucket" "$REMOVALS"
chown -R 1000:1000 "$REMOVALS"; chmod 755 /var/lib/utp; chmod 700 "$REMOVALS"
copy_removals="aws s3 sync --only-show-errors --exclude '*' --include '*.json' $REMOVALS s3://$removals_bucket"
cat > /etc/cron.d/utp-removals <<CRON
PATH=/usr/bin:/bin:/snap/bin
AWS_DEFAULT_REGION=$AWS_DEFAULT_REGION
* * * * * root $copy_removals && touch $REMOVALS/copied || logger -t utp-removals -p user.err "The list of removals was not copied"
CRON
chmod 644 /etc/cron.d/utp-removals
chmod 755 "$ETC" "$ETC/map"; chmod 644 "$ETC/database-ca.pem" "$ETC"/map/*

database=$(setting database); domain=$(setting domain)
jdbc() { echo "jdbc:postgresql://$database:5432/$1?sslmode=verify-full&sslrootcert=/etc/database-ca.pem"; }
{
    jq -r 'to_entries[] | "\(.key)=\(.value)"' <<< "$stack"
    cat <<ENV
UTP_DOMAIN=$domain
UTP_PUBLIC_URL=https://$domain
UTP_DB_URL=$(jdbc utp)
UTP_KEYCLOAK_DB_URL=$(jdbc keycloak)
UTP_TRACCAR_DB_URL=$(jdbc traccar)
UTP_DB_CA=$ETC/database-ca.pem
UTP_PLATFORM_EMAIL=$(setting platform_email)
UTP_SMTP_HOST=$(setting smtp_host)
UTP_SMTP_PORT=587
UTP_MAIL_FROM=$(setting mail_from)
UTP_MAP_DIR=$ETC/map
UTP_TRACKER_PEM=$ETC/tracker.pem
UTP_REMOVALS_DIR=$REMOVALS
UTP_LOG_GROUP=$(jq -r '.log_group // empty' <<< "$settings")
UTP_LOG_REGION=$AWS_DEFAULT_REGION
ENV
} > "$ENV_FILE"

# As a user, with a password, on a database, then psql's own arguments.
psql() {
    local user=$1 name=$3; export PGPASSWORD=$2; shift 3
    docker run --rm -i -e PGPASSWORD -e PGSSLMODE=verify-full -e PGSSLROOTCERT=/ca.pem -v "$ETC/database-ca.pem:/ca.pem:ro" \
        postgres:18-alpine psql -qAtX -v ON_ERROR_STOP=1 -h "$database" -U "$user" -d "$name" "$@"
}
administrator=$(secret database_secret | jq -er .password)
names="'utp_owner', 'utp_app', 'keycloak', 'traccar', 'utp'"
made=$(psql postgres "$administrator" postgres -c "SELECT (SELECT count(*) FROM pg_roles WHERE rolname IN ($names))
    + (SELECT count(*) FROM pg_database WHERE datname IN ($names))")
if [ "$made" = 0 ]; then
    echo "Preparing the new database"
    psql postgres "$administrator" postgres -v owner_password="$(password UTP_DB_OWNER_PASSWORD)" \
        -v app_password="$(password UTP_DB_APP_PASSWORD)" -v keycloak_password="$(password UTP_KEYCLOAK_DB_PASSWORD)" \
        -v traccar_password="$(password UTP_TRACCAR_DB_PASSWORD)" < "$PRODUCTION/database.sql"
else
    # The last thing database.sql makes is an extension in utp, so without it the preparation stopped half-way.
    # The answers go into a variable first, so that a failed connection stops here and is not taken for that.
    finished=$(psql postgres "$administrator" postgres -c "SELECT count(*) FROM pg_database WHERE datname = 'utp'")
    [ "$finished" = 0 ] || finished=$(psql postgres "$administrator" utp -c "SELECT count(*) FROM pg_extension WHERE extname = 'btree_gist'")
    [ "$finished" = 1 ] || { echo "The database was only partly prepared, and nothing was changed now. Follow \"A database that was only partly prepared\" in docs/runbooks/staging.md." >&2; exit 1; }
fi

"$PRODUCTION/deploy.sh" "$ENV_FILE" "$COMMIT"
psql utp_app "$(password UTP_DB_APP_PASSWORD)" utp < "$PRODUCTION/check-database.sql"
bash -c "$copy_removals" # Fails here, and not unnoticed, when the machine may not write to the bucket.
docker image prune -af --filter until=720h > /dev/null
