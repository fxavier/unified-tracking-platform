# 21: Self-hosted map of Mozambique (TASK-077)

**What to build:** The development basemap is replaced by one that UTP hosts itself, so that no third party learns what customers look at.

**Blocked by:** 07 (Positions on the live map)

**Status:** done

**Spec:** `specification-1.2.0.md` ADR-016

- [x] One documented command produces the map file for Mozambique, with a margin across the borders, from a pinned Protomaps build
- [x] Opening every map screen makes no request to a third party, fonts and icons included. A test or a content security policy enforces it
- [x] The map works locally with one command, and its address is configuration
- [x] OpenStreetMap attribution is visible
- [x] Labels are in Portuguese where the data has them
- [x] The map file is not committed to git. Its size, build date and refresh steps are in `docs/runbooks/`
- [x] The map opens in a usable state on a phone with a slow 3G profile; the measured time is recorded

## Comments

2026-12-24: A person must compare the map with the real pilot routes before launch (ticket 27). If rural detail is too thin, ADR-016 names the fallback.

## Comments

2026-12-24: Done. Highest zoom 14 (324 MB); 15 would be 861 MB. Served by UTP's own web server, so the content security policy can forbid every other address. Size, build date, refresh steps and loading times are in `docs/runbooks/map.md`.

2026-12-24: The web app always asks its own address for `/map/mozambique.pmtiles`. Only the directory behind it is a setting, because the security policy allows no other address.
