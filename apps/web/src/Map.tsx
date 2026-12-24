import { type Map as MapLibre, Map as MapLibreMap, NavigationControl, setWorkerUrl, type StyleSpecification } from 'maplibre-gl'
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url'
import 'maplibre-gl/dist/maplibre-gl.css'
import { type ReactNode, useEffect, useRef, useState } from 'react'

// The library looks for its worker beside its own file, which no longer exists once bundled.
setWorkerUrl(workerUrl)

// For development only: OpenStreetMap's servers do not allow heavy use, and they would see what customers look at.
// Set VITE_MAP_STYLE to the self-hosted style (TASK-077, ADR-016) before going live.
const developmentStyle: StyleSpecification = {
  version: 8,
  sources: {
    osm: {
      type: 'raster',
      tiles: ['https://tile.openstreetmap.org/{z}/{x}/{y}.png'],
      tileSize: 256,
      attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>',
    },
  },
  layers: [{ id: 'osm', type: 'raster', source: 'osm' }],
}

const MAPUTO: [number, number] = [32.58, -25.95]

/** Shows a map and hands it to {@code children} once it can be drawn on. */
export function MapView({ label, children }: { label: string; children: (map: MapLibre) => ReactNode }) {
  const container = useRef<HTMLDivElement>(null)
  const [map, setMap] = useState<MapLibre>()

  useEffect(() => {
    const created = new MapLibreMap({
      container: container.current!,
      style: import.meta.env.VITE_MAP_STYLE ?? developmentStyle,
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
