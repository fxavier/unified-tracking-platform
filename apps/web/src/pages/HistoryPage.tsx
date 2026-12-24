import { useMutation } from '@tanstack/react-query'
import { type GeoJSONSource, LngLatBounds, type Map as MapLibre, Marker } from 'maplibre-gl'
import { useContext, useEffect, useState } from 'react'
import { formatTime, fromLocalInput, toLocalInput, useApi, useOrganization } from '../api'
import { MapView } from '../Map'
import { PurposeContext, PurposeSelect } from '../purpose'
import { Button, Card, ErrorMessage, formValues, Input, Select } from '../ui'
import { useEntities } from './FleetPage'

type Position = { recordedAt: string; latitude: number; longitude: number; speedKmh: number | null; ignition: boolean | null }

const DAY = 24 * 3600_000

export function HistoryPage() {
  const api = useApi()
  const { timeZone } = useOrganization()
  const [purpose] = useContext(PurposeContext)
  const entities = useEntities()
  const [opened] = useState(() => Date.now())
  const [problem, setProblem] = useState('')
  // A mutation, because repeating a request by itself would put views in the audit log that nobody made.
  const history = useMutation({
    mutationFn: ({ entityId, from, to }: { entityId: string; from: string; to: string }) =>
      api<Position[]>(`/tracking/entities/${entityId}/history?${new URLSearchParams({ from, to, purpose })}`),
  })

  return (
    <>
      <Card title="Histórico">
        <form
          className="grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-5"
          onSubmit={(event) => {
            event.preventDefault()
            const values = formValues(event.currentTarget) as { entityId: string; from: string; to: string }
            const from = fromLocalInput(values.from, timeZone)
            const to = fromLocalInput(values.to, timeZone)
            const length = Date.parse(to) - Date.parse(from)
            const wrong = length <= 0 ? 'O fim tem de ser depois do início.' : length > 7 * DAY ? 'O período pode ter no máximo 7 dias.' : ''
            setProblem(wrong)
            if (!wrong) history.mutate({ entityId: values.entityId, from, to })
          }}
        >
          <Select label="Veículo ou ativo" name="entityId" required>
            {entities.data?.map(({ id, name }) => (
              <option key={id} value={id}>
                {name}
              </option>
            ))}
          </Select>
          <Input label="De" name="from" type="datetime-local" required defaultValue={toLocalInput(opened - DAY, timeZone)} />
          <Input label="Até" name="to" type="datetime-local" required defaultValue={toLocalInput(opened + 60_000, timeZone)} />
          <PurposeSelect />
          <Button type="submit" disabled={history.isPending || !entities.data}>
            Ver percurso
          </Button>
        </form>
        {problem && (
          <p role="alert" className="mt-2 text-sm font-medium text-red-700">
            {problem}
          </p>
        )}
        <ErrorMessage error={entities.error ?? history.error} />
        {history.data?.length === 0 && <p className="mt-2 text-sm">Não há posições neste período.</p>}
      </Card>
      <MapView label="Percurso">{(map) => history.data?.length ? <Route map={map} positions={history.data} /> : null}</MapView>
    </>
  )
}

function Route({ map, positions }: { map: MapLibre; positions: Position[] }) {
  const { timeZone } = useOrganization()
  const [chosen, setChosen] = useState(0)
  const index = Math.min(chosen, positions.length - 1)
  const { recordedAt, latitude, longitude, speedKmh, ignition } = positions[index]!
  const [marker] = useState(() => new Marker({ color: '#1d4ed8' }))

  useEffect(() => {
    const coordinates = positions.map(({ longitude, latitude }) => [longitude, latitude] as [number, number])
    const line = { type: 'Feature' as const, properties: {}, geometry: { type: 'LineString' as const, coordinates } }
    const existing = map.getSource<GeoJSONSource>('route')
    if (existing) {
      existing.setData(line)
    } else {
      map.addSource('route', { type: 'geojson', data: line })
      map.addLayer({ id: 'route', type: 'line', source: 'route', paint: { 'line-color': '#1d4ed8', 'line-width': 4 } })
    }
    map.fitBounds(coordinates.reduce((bounds, point) => bounds.extend(point), new LngLatBounds()), { padding: 60, maxZoom: 15, animate: false })
    setChosen(0)
  }, [map, positions])

  useEffect(
    () => () => {
      marker.remove()
      // The map itself may be gone already when the whole page closes.
      if (map.style && map.getLayer('route')) map.removeLayer('route').removeSource('route')
    },
    [map, marker],
  )

  useEffect(() => {
    marker.setLngLat([longitude, latitude]).addTo(map)
  }, [map, marker, longitude, latitude])

  return (
    <Card title={`${positions.length} posições`}>
      <label className="block text-sm">
        Momento
        <input type="range" className="mt-1 w-full" min={0} max={positions.length - 1} value={index} onChange={(event) => setChosen(Number(event.target.value))} />
      </label>
      <p aria-live="polite">
        {formatTime(recordedAt, timeZone)}
        {speedKmh !== null && `, ${Math.round(speedKmh)} km/h`}
        {ignition !== null && `, ignição ${ignition ? 'ligada' : 'desligada'}`}
      </p>
    </Card>
  )
}
