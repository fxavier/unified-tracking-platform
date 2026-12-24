#!/bin/sh
# Produces the map of Mozambique, with a margin across the borders. See docs/runbooks/map.md.
#   infrastructure/map/extract.sh [build date] [highest zoom]
set -eu
BUILD=${1:-20261224}
ZOOM=${2:-14}
cd "$(dirname "$0")"
docker run --rm --user "$(id -u):$(id -g)" -v "$PWD:/map" protomaps/go-pmtiles:v1.31.2 extract \
    "https://build.protomaps.com/$BUILD.pmtiles" /map/new.pmtiles --bbox=29.7,-27.4,41.4,-9.9 --maxzoom="$ZOOM"
docker run --rm -v "$PWD:/map:ro" protomaps/go-pmtiles:v1.31.2 verify /map/new.pmtiles
# In one step, so that nobody is served half a file.
mv new.pmtiles mozambique.pmtiles
ls -l mozambique.pmtiles
shasum -a 256 mozambique.pmtiles 2>/dev/null || sha256sum mozambique.pmtiles
