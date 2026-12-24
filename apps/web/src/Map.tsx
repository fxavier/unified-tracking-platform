import { layers, namedFlavor } from '@protomaps/basemaps'
import { addProtocol, type Map as MapLibre, Map as MapLibreMap, NavigationControl, setWorkerUrl, type StyleSpecification } from 'maplibre-gl'
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url'
import 'maplibre-gl/dist/maplibre-gl.css'
import { Protocol } from 'pmtiles'
import { type ReactNode, useEffect, useRef, useState } from 'react'

// The library looks for its worker beside its own file, which no longer exists once bundled.
setWorkerUrl(workerUrl)

addProtocol('pmtiles', new Protocol().tile)

// Everything comes from UTP's own address, so that nobody else learns what customers look at (ADR-016). The web server's
// security policy enforces it. The map file itself is made by infrastructure/map/extract.sh.
const mapStyle: StyleSpecification = {
  version: 8,
  glyphs: `${location.origin}/map-assets/fonts/{fontstack}/{range}.pbf`,
  sprite: `${location.origin}/map-assets/sprites/light`,
  sources: {
    protomaps: {
      type: 'vector',
      url: `pmtiles://${location.origin}/map/mozambique.pmtiles`,
      attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>, <a href="https://protomaps.com">Protomaps</a>',
    },
  },
  layers: layers('protomaps', namedFlavor('light'), { lang: 'pt' }),
}

const MAPUTO: [number, number] = [32.58, -25.95]

/** Shows a map and hands it to {@code children} once it can be drawn on. */
export function MapView({ label, children }: { label: string; children: (map: MapLibre) => ReactNode }) {
  const container = useRef<HTMLDivElement>(null)
  const [map, setMap] = useState<MapLibre>()

  useEffect(() => {
    const created = new MapLibreMap({
      container: container.current!,
      style: mapStyle,
      center: MAPUTO,
      zoom: 6,
    })
    created.addControl(new NavigationControl({ showCompass: false }))
    // "style.load" rather than "load": the page must work even when the background tiles do not arrive.
    created.once('style.load', () => setMap(created))
    return () => {
      setMap(undefined)
      created.remove()
    }
  }, [])

  return (
    <>
      <div ref={container} role="region" aria-label={label} className="h-[60vh] min-h-80 w-full rounded border border-slate-300" />
      {map && children(map)}
    </>
  )
}
