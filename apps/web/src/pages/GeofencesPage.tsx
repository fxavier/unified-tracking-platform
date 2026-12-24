import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type GeoJSONSource, LngLatBounds, type Map as MapLibre, type MapMouseEvent } from 'maplibre-gl'
import { useEffect, useRef, useState } from 'react'
import { formatTime, type Page, useApi, useOrganization } from '../api'
import { MapView } from '../Map'
import { Button, Card, Checkbox, ErrorMessage, Input, Problem, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

type Point = { latitude: number; longitude: number }
type Shape = { circle: { center: Point; radiusMeters: number } | null; polygon: Point[] | null }
type Geofence = Shape & { id: string; name: string; active: boolean; entityIds: string[] }
type Crossing = { id: string; geofenceName: string; entityId: string; transition: 'ENTERED' | 'EXITED'; occurredAt: string }
/** What is being drawn: the centre alone for a circle, every corner for a polygon. */
type Draft = { kind: 'circle' | 'polygon'; points: Point[]; radiusMeters: number }

const emptyDraft: Draft = { kind: 'circle', points: [], radiusMeters: 200 }

function draftOf({ circle, polygon }: Geofence): Draft {
  return circle
    ? { kind: 'circle', points: [circle.center], radiusMeters: circle.radiusMeters }
    : { ...emptyDraft, kind: 'polygon', points: polygon ?? [] }
}

function shapeOf({ kind, points, radiusMeters }: Draft): Shape {
  return kind === 'circle'
    ? { circle: points[0] ? { center: points[0], radiusMeters } : null, polygon: null }
    : { circle: null, polygon: points }
}

export function GeofencesPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id: organizationId, permissions } = useOrganization()
  const canManage = permissions.includes('geofence:manage')
  const geofences = useQuery({ queryKey: [organizationId, 'geofences'], queryFn: () => api<Geofence[]>('/geofences') })
  const entities = useEntities()
  const [editing, setEditing] = useState<Geofence>()
  const [draft, setDraft] = useState(emptyDraft)
  const map = useRef<MapLibre>(null)
  const edit = (geofence?: Geofence) => {
    setEditing(geofence)
    setDraft(geofence ? draftOf(geofence) : emptyDraft)
  }
  const refresh = () => queries.invalidateQueries({ queryKey: [organizationId] })
  const save = useMutation({
    mutationFn: (body: object) =>
      editing ? api(`/geofences/${editing.id}`, { method: 'PUT', body }) : api('/geofences', { method: 'POST', body }),
    onSuccess: () => {
      edit()
      return refresh()
    },
  })
  const remove = useMutation({
    mutationFn: (id: string) => api(`/geofences/${id}`, { method: 'DELETE' }),
    onSuccess: refresh,
  })
  const addPoint = (point: Point) =>
    setDraft((current) => ({ ...current, points: current.kind === 'circle' ? [point] : [...current.points, point] }))
  const complete = draft.points.length >= (draft.kind === 'circle' ? 1 : 3)

  return (
    <>
      <MapView label="Mapa das geocercas">
        {(created) => {
          map.current = created
          return <Shapes map={created} shapes={(geofences.data ?? []).filter(({ id }) => id !== editing?.id)} draft={draft} onClick={canManage ? addPoint : undefined} />
        }}
      </MapView>
      {canManage && geofences.data && entities.data && (
        <Card title={editing ? `Editar ${editing.name}` : 'Nova geocerca'}>
          <form
            key={editing?.id ?? 'new'}
            className="space-y-3"
            onSubmit={(event) => {
              event.preventDefault()
              const form = event.currentTarget
              const data = new FormData(form)
              if (!complete) return
              save.mutate(
                { name: data.get('name'), active: data.get('active') === 'on', entityIds: data.getAll('entity'), ...shapeOf(draft) },
                { onSuccess: () => form.reset() },
              )
            }}
          >
            <div className="grid gap-3 sm:grid-cols-3">
              <Input label="Nome" name="name" defaultValue={editing?.name} required maxLength={120} />
              <Select
                label="Forma"
                value={draft.kind}
                onChange={(event) => setDraft({ ...draft, kind: event.target.value as Draft['kind'], points: [] })}
              >
                <option value="circle">Círculo</option>
                <option value="polygon">Polígono</option>
              </Select>
              {draft.kind === 'circle' && (
                <Input
                  label="Raio (metros)"
                  type="number"
                  min={50}
                  max={100000}
                  required
                  value={draft.radiusMeters || ''}
                  onChange={(event) => setDraft({ ...draft, radiusMeters: Number(event.target.value) })}
                />
              )}
            </div>
            <p className="text-sm">
              {draft.kind === 'circle' ? 'Clique no mapa para marcar o centro.' : `Clique no mapa para marcar cada canto (${draft.points.length} marcados).`}
            </p>
            <div className="flex flex-wrap gap-2">
              {/* The map can be moved with the arrow keys, so this draws without a mouse. */}
              <Button
                secondary
                onClick={() => {
                  const center = map.current?.getCenter()
                  if (center) addPoint({ latitude: center.lat, longitude: center.lng })
                }}
              >
                Marcar o centro do mapa
              </Button>
              <Button secondary disabled={draft.points.length === 0} onClick={() => setDraft({ ...draft, points: draft.points.slice(0, -1) })}>
                Desfazer último ponto
              </Button>
            </div>
            <Checkbox label="Ativa" name="active" defaultChecked={editing?.active ?? true} />
            <fieldset>
              <legend className="text-sm font-medium">Veículos e ativos vigiados</legend>
              <div className="mt-1 grid gap-1 sm:grid-cols-3">
                {entities.data
                  .filter(({ id, status }) => status === 'ACTIVE' || editing?.entityIds.includes(id))
                  .map(({ id, name }) => (
                    <Checkbox key={id} label={name} name="entity" value={id} defaultChecked={editing?.entityIds.includes(id)} />
                  ))}
              </div>
            </fieldset>
            <div className="flex gap-2">
              <Button type="submit" disabled={save.isPending || !complete}>
                Guardar
              </Button>
              {editing && (
                <Button secondary onClick={() => edit()}>
                  Cancelar
                </Button>
              )}
            </div>
            {save.error && draft.kind === 'polygon' ? (
              <Problem>Não foi possível guardar. Verifique se os lados do polígono não se cruzam.</Problem>
            ) : (
              <ErrorMessage error={save.error} />
            )}
          </form>
        </Card>
      )}
      <Card title="Geocercas">
        <Table headers={['Nome', 'Forma', 'Estado', 'Vigia', '']}>
          {geofences.data?.map((geofence) => (
            <tr key={geofence.id}>
              <td>{geofence.name}</td>
              <td>{geofence.circle ? `Círculo de ${geofence.circle.radiusMeters} m` : 'Polígono'}</td>
              <td>{geofence.active ? 'Ativa' : 'Inativa'}</td>
              <td>{entities.data?.filter(({ id }) => geofence.entityIds.includes(id)).map(({ name }) => name).join(', ')}</td>
              <td className="space-x-2 whitespace-nowrap">
                <Button secondary onClick={() => map.current?.fitBounds(boundsOf(geofence), { padding: 60, maxZoom: 16 })}>
                  Ver no mapa
                </Button>
                {canManage && (
                  <>
                    <Button secondary onClick={() => edit(geofence)}>
                      Editar
                    </Button>
                    <Button
                      secondary
                      onClick={() => confirm(`Eliminar ${geofence.name}? O registo das suas passagens também é eliminado.`) && remove.mutate(geofence.id)}
                    >
                      Eliminar
                    </Button>
                  </>
                )}
              </td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={geofences.error ?? remove.error} />
      </Card>
      <Crossings />
    </>
  )
}

function Crossings() {
  const api = useApi()
  const { id, timeZone } = useOrganization()
  const names = new Map(useEntities().data?.map((entity) => [entity.id, entity.name]))
  const crossings = useInfiniteQuery({
    queryKey: [id, 'crossings'],
    queryFn: ({ pageParam }) => api<Page<Crossing>>(`/crossings${pageParam ? `?cursor=${pageParam}` : ''}`),
    initialPageParam: '',
    getNextPageParam: (page) => page.next,
    refetchInterval: 15_000,
  })
  return (
    <Card title="Passagens">
      <Table headers={['Data', 'Veículo ou ativo', 'Passagem', 'Geocerca']}>
        {crossings.data?.pages.flatMap(({ items }) =>
          items.map((crossing) => (
            <tr key={crossing.id}>
              <td>{formatTime(crossing.occurredAt, timeZone)}</td>
              <td>{names.get(crossing.entityId)}</td>
              <td>{crossing.transition === 'ENTERED' ? 'Entrou' : 'Saiu'}</td>
              <td>{crossing.geofenceName}</td>
            </tr>
          )),
        )}
      </Table>
      {crossings.hasNextPage && (
        <Button secondary onClick={() => void crossings.fetchNextPage()}>
          Ver mais
        </Button>
      )}
      <ErrorMessage error={crossings.error} />
    </Card>
  )
}

/** The outline as [longitude, latitude], closed. A circle becomes 64 straight sides. */
function outline({ circle, polygon }: Shape): [number, number][] {
  if (polygon) return [...polygon, ...polygon.slice(0, 1)].map(({ longitude, latitude }) => [longitude, latitude])
  if (!circle) return []
  const { latitude, longitude } = circle.center
  const north = circle.radiusMeters / 111_195
  const east = north / Math.cos((latitude * Math.PI) / 180)
  return Array.from({ length: 65 }, (_, i) => {
    const angle = (i / 64) * 2 * Math.PI
    return [longitude + east * Math.cos(angle), latitude + north * Math.sin(angle)]
  })
}

function boundsOf(shape: Shape) {
  return outline(shape).reduce((bounds, point) => bounds.extend(point), new LngLatBounds())
}

function Shapes({ map, shapes, draft, onClick }: { map: MapLibre; shapes: Geofence[]; draft: Draft; onClick?: (point: Point) => void }) {
  const framed = useRef(false)

  useEffect(() => {
    const feature = (shape: Shape, drawing: boolean) => ({
      type: 'Feature' as const,
      properties: { drawing },
      geometry: { type: 'Polygon' as const, coordinates: [outline(shape)] },
    })
    const data = {
      type: 'FeatureCollection' as const,
      features: [
        ...shapes.map((shape) => feature(shape, false)),
        ...(draft.points.length > 0 ? [feature(shapeOf(draft), true)] : []),
        ...draft.points.map(({ longitude, latitude }) => ({
          type: 'Feature' as const,
          properties: { drawing: true },
          geometry: { type: 'Point' as const, coordinates: [longitude, latitude] },
        })),
      ],
    }
    const existing = map.getSource<GeoJSONSource>('geofences')
    if (existing) {
      existing.setData(data)
    } else {
      const color = ['case', ['get', 'drawing'], '#b45309', '#1d4ed8'] as unknown as string
      map.addSource('geofences', { type: 'geojson', data })
      map.addLayer({ id: 'geofence-area', type: 'fill', source: 'geofences', paint: { 'fill-color': color, 'fill-opacity': 0.2 } })
      map.addLayer({ id: 'geofence-line', type: 'line', source: 'geofences', paint: { 'line-color': color, 'line-width': 2 } })
      map.addLayer({
        id: 'geofence-point',
        type: 'circle',
        source: 'geofences',
        filter: ['==', ['geometry-type'], 'Point'],
        paint: { 'circle-color': color, 'circle-radius': 5 },
      })
    }
    // Frames everything once, then leaves the view to the person.
    if (shapes.length > 0 && !framed.current) {
      framed.current = true
      map.fitBounds(shapes.reduce((bounds, shape) => bounds.extend(boundsOf(shape)), new LngLatBounds()), { padding: 60, maxZoom: 14, animate: false })
    }
  }, [map, shapes, draft])

  useEffect(() => {
    if (!onClick) return
    const click = ({ lngLat }: MapMouseEvent) => onClick({ latitude: lngLat.lat, longitude: lngLat.lng })
    map.on('click', click)
    return () => {
      map.off('click', click)
    }
  }, [map, onClick])
  return null
}
