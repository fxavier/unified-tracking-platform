#!/usr/bin/env bash
# Runs the TASK-068 build and writes everything needed to judge it to result.txt.
# Usage: ./verify.sh [postgis image]
set -uo pipefail
cd "$(dirname "$0")"

image="${1:-postgis/postgis:18-3.6}"

if [[ -z "${JAVA_HOME:-}" || "$("$JAVA_HOME/bin/java" -version 2>&1)" != *'version "25'* ]]; then
    if [[ -x /usr/libexec/java_home ]] && home="$(/usr/libexec/java_home -v 25 -F 2>/dev/null)"; then
        export JAVA_HOME="$home"
    else
        echo "JDK 25 not found. Install Temurin 25 or set JAVA_HOME." >&2
        exit 1
    fi
fi
if ! docker info >/dev/null 2>&1; then
    echo "Docker is not running. Start it and try again." >&2
    exit 1
fi

{
    echo "== environment"
    uname -sm
    "$JAVA_HOME/bin/java" -version 2>&1
    ./mvnw -version
    docker version --format 'Docker {{.Server.Version}} {{.Server.Arch}}'
    echo "image: $image"
    echo "== build"
    ./mvnw -B -ntp clean verify -Dpostgis.image="$image"
    status=$?
    echo "== dependencies"
    ./mvnw -B -ntp dependency:list -DincludeScope=test
    echo "== exit status: $status"
} 2>&1 | tee result.txt

grep -q '^== exit status: 0$' result.txt
