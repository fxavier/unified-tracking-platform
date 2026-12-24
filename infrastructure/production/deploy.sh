#!/bin/sh
# Starts a version of UTP, or goes back to an earlier one. A version is the commit its images were built from.
#   infrastructure/production/deploy.sh /etc/utp/production.env <commit>
set -eu
ENV_FILE=$(realpath "${1:?Usage: deploy.sh <env file> <commit>}")
export UTP_VERSION="${2:?Usage: deploy.sh <env file> <commit>}"
cd "$(dirname "$0")"
compose() { docker compose --env-file "$ENV_FILE" -f compose.yml "$@"; }
# Fails here, before anything stops, when a value is missing or an image does not exist.
compose config --quiet
[ "${UTP_REGISTRY:-}" = local ] || compose pull --quiet
compose up -d --wait --wait-timeout 600 --remove-orphans
./check.sh "$ENV_FILE"
