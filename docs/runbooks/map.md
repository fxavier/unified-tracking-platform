# The map of Mozambique

The web app draws its map from one file, `mozambique.pmtiles`, which the web server serves at `/map/`. Nothing on a map
screen comes from anyone else: the fonts and icons are part of the web app, and the web server's content security policy
blocks every other address (ADR-016).

## Make or refresh the file

Every three months, or when a road is missing that OpenStreetMap already has:

1. Choose a build from <https://maps.protomaps.com/builds/>. Protomaps keeps each one for about a week only.
2. Run `infrastructure/map/extract.sh 20261224`, with the date of the build. It needs Docker, 400 MB of disk and, on a
   fast connection, less than a minute.
3. Open the map locally (`docker compose up --wait`) and look at Maputo, Beira, Nampula and one rural route.
4. Copy the file to where the production web server reads it (`UTP_MAP_DIR`, see `production.md`). Nothing needs to be
   restarted. Browsers may use the previous file for one more day.
5. Keep the file in the map bucket, because its build disappears, and add a line to the table.

| Build | Highest zoom | Size | SHA-256 |
|---|---|---|---|
| 2026-12-24 | 14 | 324 MB | `8c7cd3987eb6c48c7c6275d6b896d50b27e7f82f24c9d8a5304a7399b946be81` |

The second argument is the highest zoom. Zoom 15 adds detail to buildings and takes 861 MB. Closer zooms are drawn from
the highest one in the file.

The area is longitude 29.7 to 41.4 and latitude -27.4 to -9.9, which leaves about 50 km around the borders. Outside it
the map is empty.

## Fonts and icons

`apps/web/public/map-assets` comes from <https://github.com/protomaps/basemaps-assets>, commit `028c18f7`. Fonts are Noto
Sans under the SIL Open Font License. Only the characters of languages written in the Latin alphabet are included.

## Measured loading time

2026-12-24, simulated in Chrome: a phone with a processor 4 times slower than a laptop, and slow 3G (400 kbit/s, 2 s
delay for each request).

| | Vehicles listed | Map complete | Transferred |
|---|---|---|---|
| First visit | 30 s | 50 s | 921 KB |
| Later visits | 19 s | 33 s | 230 KB |

Most of the time before the list appears is spent signing in, which needs about ten requests one after the other.
