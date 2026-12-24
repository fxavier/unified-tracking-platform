import { useMutation } from '@tanstack/react-query'
import { type GeoJSONSource, LngLatBounds, type Map as MapLibre, Marker } from 'maplibre-gl'
import { useContext, useEffect, useState } from 'react'
import { formatTime, fromLocalInput, toLocalInput, useApi, useOrganization } from '../api'
import { MapView } from '../Map'
import { PurposeContext, PurposeOptions, PurposeSelect } from '../purpose'
import { Button, Card, ErrorMessage, formValues, Input, Problem, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

type Position = { recordedAt: string; latitude: number; longitude: number; speedKmh: number | null; ignition: boolean | null }

type Trip = { startedAt: string; endedAt: string; inProgress: boolean; distanceMeters: number; estimated: boolean }
type Request = { entityId: string; from: string; to: string }

const DAY = 24 * 3600_000
// A period that ended this little before it was asked for still counts as reaching the present: the fields hold whole minutes.
const PRESENT = 5 * 60_000

export function HistoryPage() {
  const api = useApi()
  const { timeZone, permissions } = useOrganization()
  const [purpose] = useContext(PurposeContext)
  const entities = useEntities()
  const [opened] = useState(() => Date.now())
  const [problem, setProblem] = useState('')
  const [asked, setAsked] = useState<Request>()
  // Mutations, because repeating a request by itself would put views in the audit log that nobody made.
  const route = useMutation({
    mutationFn: ({ entityId, from, to }: Request) =>
      api<Position[]>(`/tracking/entities/${entityId}/history?${new URLSearchParams({ from, to, purpose })}`),
  })
  const trips = useMutation({
    mutationFn: (request: Request) => api<Trip[]>(`/reports/trips?${new URLSearchParams({ ...request, purpose })}`),
  })

  return (
    <>
      <Card title="Histórico e viagens">
        <form
          className="grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-4"
          onSubmit={(event) => {
            event.preventDefault()
            const values = formValues(event.currentTarget) as Request
            const request = { entityId: values.entityId, from: fromLocalInput(values.from, timeZone), to: fromLocalInput(values.to, timeZone) }
            const wantsTrips = (event.nativeEvent as SubmitEvent).submitter?.id === 'trips'
            const wrong = problemWith(request, wantsTrips ? 31 : 7)
            setProblem(wrong)
            if (wrong) return
            setAsked(request)
            route.reset()
            trips.reset()
            if (wantsTrips) trips.mutate(request)
            else route.mutate(request)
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
          <div className="flex flex-wrap gap-2 sm:col-span-2 lg:col-span-4">
            <Button type="submit" id="trips" disabled={trips.isPending || !entities.data}>
              Ver viagens
            </Button>
            <Button type="submit" secondary disabled={route.isPending || !entities.data}>
              Ver percurso
            </Button>
          </div>
        </form>
        {problem && <Problem>{problem}</Problem>}
        <ErrorMessage error={entities.error ?? route.error ?? trips.error} />
        {route.data?.length === 0 && <p className="mt-2 text-sm">Não há posições neste período.</p>}
      </Card>
      {asked && trips.data && (
        <Card title="Viagens">
          <Table headers={['Início', 'Fim', 'Distância', '']}>
            {trips.data.map((trip) => (
              <tr key={trip.startedAt}>
                <td>{formatTime(trip.startedAt, timeZone)}</td>
                <td>
                  {trip.inProgress && Date.parse(asked.to) >= trips.submittedAt - PRESENT ? 'Em curso' : formatTime(trip.endedAt, timeZone)}
                </td>
                <td>{formatDistance(trip)}</td>
                <td>
                  <Button
                    secondary
                    onClick={() =>
                      // The end of a period is not part of it, but the end of a trip is.
                      route.mutate({ ...asked, from: trip.startedAt, to: new Date(Date.parse(trip.endedAt) + 1000).toISOString() })
                    }
                  >
                    Ver percurso
                  </Button>
                </td>
              </tr>
            ))}
          </Table>
          <p className="mt-2 text-sm">
            {trips.data.length === 0
              ? 'Não há viagens neste período.'
              : `Total: ${formatDistance({
                  distanceMeters: trips.data.reduce((sum, trip) => sum + trip.distanceMeters, 0),
                  estimated: trips.data.some((trip) => trip.estimated),
                })}. Uma viagem cortada pelo início ou fim do período aparece só em parte.`}
          </p>
        </Card>
      )}
      <MapView label="Percurso">{(map) => (route.data?.length ? <Route map={map} positions={route.data} /> : null)}</MapView>
      {asked && permissions.includes('reports:export') && <Export key={JSON.stringify(asked)} request={asked} />}
    </>
  )
}

function problemWith({ from, to }: Request, longestDays: number) {
  const length = Date.parse(to) - Date.parse(from)
  if (length <= 0) return 'O fim tem de ser depois do início.'
  return length > longestDays * DAY ? `O período pode ter no máximo ${longestDays} dias.` : ''
}

function formatDistance({ distanceMeters, estimated }: { distanceMeters: number; estimated: boolean }) {
  const kilometres = new Intl.NumberFormat('pt', { maximumFractionDigits: 1 }).format(distanceMeters / 1000)
  return `${kilometres} km${estimated ? ' (estimativa)' : ''}`
}

function Export({ request }: { request: Request }) {
  const api = useApi()
  const { timeZone } = useOrganization()
  const [problem, setProblem] = useState('')
  const create = useMutation({
    mutationFn: (body: Record<string, string>) => api<{ path: string; expiresAt: string }>('/exports', { method: 'POST', body }),
  })
  return (
    <Card title="Exportar este período (CSV)">
      <form
        className="grid items-end gap-3 sm:grid-cols-3"
        onSubmit={(event) => {
          event.preventDefault()
          const values = formValues(event.currentTarget)
          const purpose = event.currentTarget.elements.namedItem('purpose') as HTMLSelectElement
          const wrong = problemWith(request, values.kind === 'TRIPS' ? 31 : 7)
          setProblem(wrong)
          if (!wrong) create.mutate({ ...request, ...values }, { onSuccess: () => void (purpose.value = '') })
        }}
      >
        <Select label="Conteúdo" name="kind">
          <option value="TRIPS">Viagens</option>
          <option value="HISTORY">Todas as posições</option>
        </Select>
        {/* Asked every time, and not taken from the one chosen for looking. */}
        <Select label="Finalidade da exportação (fica registada)" name="purpose" required defaultValue="">
          <PurposeOptions />
        </Select>
        <Button type="submit" disabled={create.isPending}>
          Exportar
        </Button>
      </form>
      {problem && <Problem>{problem}</Problem>}
      <ErrorMessage error={create.error} />
      {create.data && (
        <p role="status" className="mt-2 text-sm">
          {/* A new tab, because a link that no longer works opens a page that says so. */}
          <a className="font-medium text-blue-700 underline" href={`/api/v1${create.data.path}`} target="_blank" rel="noopener">
            Descarregar ficheiro
          </a>{' '}
          (a ligação funciona até {formatTime(create.data.expiresAt, timeZone)}, para quem a tiver, enquanto o seu acesso o permitir)
        </p>
      )}
    </Card>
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
