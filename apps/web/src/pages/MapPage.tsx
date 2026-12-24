import { useQuery } from '@tanstack/react-query'
import { LngLatBounds, type Map as MapLibre, Marker } from 'maplibre-gl'
import { useEffect, useRef } from 'react'
import { formatTime, useApi, useOrganization } from '../api'
import { MapView } from '../Map'
import { Button, Card, ErrorMessage, Table } from '../ui'
import { type Entity, useEntities } from './FleetPage'

type LatestPosition = {
  entityId: string
  recordedAt: string
  latitude: number
  longitude: number
  speedKmh: number | null
  heading: number | null
  batteryPercentage: number | null
  ignition: boolean | null
}
type Located = LatestPosition & { entity: Entity; ageSeconds: number; stale: boolean }

const STALE_AFTER_SECONDS = 10 * 60

function useLocated() {
  const api = useApi()
  const { id } = useOrganization()
  const entities = useEntities()
  // Polling pauses by itself while the tab is hidden (ADR-017).
  const latest = useQuery({
    queryKey: [id, 'latest'],
    queryFn: () => api<{ now: string; positions: LatestPosition[] }>('/tracking/latest'),
    refetchInterval: 5000,
  })
  const located: Located[] = (latest.data?.positions ?? []).flatMap((position) => {
    const entity = entities.data?.find(({ id }) => id === position.entityId)
    const ageSeconds = Math.max(0, (Date.parse(latest.data!.now) - Date.parse(position.recordedAt)) / 1000)
    return entity ? [{ ...position, entity, ageSeconds, stale: ageSeconds > STALE_AFTER_SECONDS }] : []
  })
  return { located, loaded: latest.isSuccess && entities.isSuccess, error: latest.error ?? entities.error }
}

export function formatAge(seconds: number) {
  const format = new Intl.RelativeTimeFormat('pt', { numeric: 'always' })
  if (seconds < 60) return format.format(-Math.round(seconds), 'second')
  if (seconds < 3600) return format.format(-Math.round(seconds / 60), 'minute')
  if (seconds < 86400) return format.format(-Math.round(seconds / 3600), 'hour')
  return format.format(-Math.round(seconds / 86400), 'day')
}

export function MapPage() {
  const { located, loaded, error } = useLocated()
  const { timeZone } = useOrganization()
  const map = useRef<MapLibre>(null)

  return (
    <>
      <ErrorMessage error={error} />
      <MapView label="Mapa da frota">
        {(created) => {
          map.current = created
          return <Markers map={created} located={located} loaded={loaded} />
        }}
      </MapView>
      <Card title="Última posição">
        <Table headers={['Nome', 'Recebida', 'Velocidade', 'Rumo', 'Ignição', 'Bateria', '']}>
          {located.map((position) => (
            <tr key={position.entityId} className={position.stale ? 'text-slate-500' : ''}>
              <td>{position.entity.name}</td>
              <td title={formatTime(position.recordedAt, timeZone)}>
                {formatAge(position.ageSeconds)}
                {position.stale && <strong> (desatualizada)</strong>}
              </td>
              <td>{position.speedKmh !== null && `${Math.round(position.speedKmh)} km/h`}</td>
              <td>{position.heading !== null && `${Math.round(position.heading)}°`}</td>
              <td>{position.ignition !== null && (position.ignition ? 'Ligada' : 'Desligada')}</td>
              <td>{position.batteryPercentage !== null && `${position.batteryPercentage}%`}</td>
              <td>
                <Button secondary onClick={() => map.current?.flyTo({ center: [position.longitude, position.latitude], zoom: 15 })}>
                  Ver no mapa
                </Button>
              </td>
            </tr>
          ))}
        </Table>
        {loaded && located.length === 0 && <p className="mt-2 text-sm">Ainda não há posições.</p>}
      </Card>
    </>
  )
}

function Markers({ map, located, loaded }: { map: MapLibre; located: Located[]; loaded: boolean }) {
  const markers = useRef(new Map<string, Marker>())
  const framed = useRef(false)

  useEffect(() => {
    const current = markers.current
    for (const { entityId, entity, latitude, longitude, stale } of located) {
      let marker = current.get(entityId)
      if (!marker) {
        const element = document.createElement('div')
        marker = new Marker({ element }).setLngLat([longitude, latitude]).addTo(map)
        current.set(entityId, marker)
      }
      const element = marker.getElement()
      element.textContent = entity.name
      element.classList.remove('bg-blue-700', 'bg-slate-500')
      element.classList.add('rounded', 'px-2', 'py-1', 'text-xs', 'font-medium', 'text-white', 'shadow', stale ? 'bg-slate-500' : 'bg-blue-700')
      marker.setLngLat([longitude, latitude])
    }
    for (const [entityId, marker] of current) {
      if (!located.some((position) => position.entityId === entityId)) {
        marker.remove()
        current.delete(entityId)
      }
    }
    // Frames the fleet once, then leaves the view to the person.
    if (loaded && located.length > 0 && !framed.current) {
      framed.current = true
      const bounds = new LngLatBounds()
      located.forEach(({ longitude, latitude }) => bounds.extend([longitude, latitude]))
      map.fitBounds(bounds, { padding: 60, maxZoom: 14, animate: false })
    }
  }, [map, located, loaded])

  useEffect(() => {
    const current = markers.current
    return () => {
      current.forEach((marker) => marker.remove())
      current.clear()
    }
  }, [map])
  return null
}
