import { useInfiniteQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { formatTime, type Page, useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, Table } from '../ui'
import { useEntities } from './FleetPage'
import { useGeofences } from './GeofencesPage'

type Alert = {
  id: string
  entityId: string
  type: string
  geofenceId: string | null
  occurredAt: string
  endedAt: string | null
  acknowledgedByName: string | null
  acknowledgedAt: string | null
}

const types: Record<string, string> = {
  GEOFENCE_ENTERED: 'Entrou na geocerca',
  GEOFENCE_EXITED: 'Saiu da geocerca',
  OFFLINE: 'Sem comunicar',
  OVERSPEED: 'Excesso de velocidade',
  LOW_BATTERY: 'Bateria fraca',
}

export function AlertsPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone } = useOrganization()
  const names = new Map([...(useEntities().data ?? []), ...(useGeofences().data ?? [])].map(({ id, name }) => [id, name]))
  const alerts = useInfiniteQuery({
    queryKey: [id, 'alerts'],
    queryFn: ({ pageParam }) => api<Page<Alert>>(`/alerts${pageParam ? `?cursor=${pageParam}` : ''}`),
    initialPageParam: '',
    getNextPageParam: (page) => page.next,
    refetchInterval: 15_000,
  })
  const acknowledge = useMutation({
    mutationFn: (alertId: string) => api(`/alerts/${alertId}/acknowledge`, { method: 'POST' }),
    onSuccess: () => queries.invalidateQueries({ queryKey: [id, 'alerts'] }),
  })
  return (
    <Card title="Alertas">
      <Table headers={['Data', 'Veículo ou ativo', 'Alerta', 'Fim', 'Visto por']}>
        {alerts.data?.pages.flatMap(({ items }) =>
          items.map((alert) => (
            <tr key={alert.id} className={alert.acknowledgedAt ? '' : 'font-medium'}>
              <td>{formatTime(alert.occurredAt, timeZone)}</td>
              <td>{names.get(alert.entityId)}</td>
              <td>
                {types[alert.type]} {alert.geofenceId && names.get(alert.geofenceId)}
              </td>
              {/* A crossing happens at an instant, so it has no end to show. */}
              <td>{alert.endedAt ? formatTime(alert.endedAt, timeZone) : alert.geofenceId ? '' : 'Ainda dura'}</td>
              <td>
                {alert.acknowledgedAt ? (
                  `${alert.acknowledgedByName}, ${formatTime(alert.acknowledgedAt, timeZone)}`
                ) : (
                  <Button secondary disabled={acknowledge.isPending} onClick={() => acknowledge.mutate(alert.id)}>
                    Marcar como visto
                  </Button>
                )}
              </td>
            </tr>
          )),
        )}
      </Table>
      {alerts.data?.pages[0]?.items.length === 0 && <p className="mt-2 text-sm">Não há alertas.</p>}
      {alerts.hasNextPage && (
        <Button secondary onClick={() => void alerts.fetchNextPage()}>
          Ver mais
        </Button>
      )}
      <ErrorMessage error={alerts.error ?? acknowledge.error} />
    </Card>
  )
}
