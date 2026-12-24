import { useQuery } from '@tanstack/react-query'
import { LngLatBounds, type Map as MapLibre, Marker } from 'maplibre-gl'
import { useEffect, useRef, useState } from 'react'
import { formatTime, useApi, useOrganization } from '../api'
import { MapView } from '../Map'
import { Button, Card, ErrorMessage, Table } from '../ui'
import { type Entity, useEntities } from './FleetPage'

type LatestPosition = {
  entityId: string
  recordedAt: string
  lastReportedAt: string
  latitude: number
  longitude: number
  speedKmh: number | null
  heading: number | null
  batteryPercentage: number | null
  ignition: boolean | null
}
type Located = LatestPosition & { entity: Entity; ageSeconds: number; stale: boolean; reportAgeSeconds: number }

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
  // Ages keep growing while nothing arrives: a paused or failing query renders nothing by itself.
  const [clock, setClock] = useState(() => Date.now())
  useEffect(() => {
    const timer = setInterval(() => setClock(Date.now()), 5000)
    return () => clearInterval(timer)
  }, [])
  // The server's time plus what has passed here since its answer, so that a wrong local clock does not matter.
  const sinceAnswer = Math.max(0, clock - latest.dataUpdatedAt)

  // A vehicle added while the map is open: asks for the list again, once for each id that is not in it.
  const sought = useRef(new Set<string>())
  // A new request would cancel the one under way, and positions arrive faster than a slow answer.
  const asking = useRef(false)
  const { data: known, refetch } = entities
  useEffect(() => {
    if (!known) return
    const unknown = (latest.data?.positions ?? []).filter(
      ({ entityId }) => !sought.current.has(entityId) && !known.some(({ id }) => id === entityId),
    )
    if (unknown.length === 0 || asking.current) return
    asking.current = true
    // Only a successful answer counts: after a failed one, the next positions ask again.
    void refetch().then(({ isSuccess }) => {
      asking.current = false
      if (isSuccess) unknown.forEach(({ entityId }) => sought.current.add(entityId))
    })
  }, [latest.data, known, refetch])

  const located: Located[] = (latest.data?.positions ?? []).flatMap((position) => {
    const entity = entities.data?.find(({ id }) => id === position.entityId)
    const age = (time: string) => Math.max(0, (Date.parse(latest.data!.now) + sinceAnswer - Date.parse(time)) / 1000)
    const ageSeconds = age(position.recordedAt)
    return entity && entity.status !== 'ARCHIVED' ? [{ ...position, entity, ageSeconds, stale: ageSeconds > STALE_AFTER_SECONDS, reportAgeSeconds: age(position.lastReportedAt) }] : []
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
                {position.ageSeconds - position.reportAgeSeconds > STALE_AFTER_SECONDS && (
                  <div>Comunicou {formatAge(position.reportAgeSeconds)}, sem nova localização</div>
                )}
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
