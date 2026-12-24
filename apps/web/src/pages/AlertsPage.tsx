import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { formatTime, type Page, useApi, useOrganization } from '../api'
import { Button, Card, Checkbox, ErrorMessage, Table } from '../ui'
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

function EmailChoice() {
  const api = useApi()
  const queries = useQueryClient()
  const { id } = useOrganization()
  const queryKey = [id, 'my-settings']
  const settings = useQuery({ queryKey, queryFn: () => api<{ alertEmails: boolean }>('/my-settings') })
  const save = useMutation({
    mutationFn: (alertEmails: boolean) => api('/my-settings', { method: 'PUT', body: { alertEmails } }),
    onSuccess: () => queries.invalidateQueries({ queryKey }),
  })
  if (!settings.data) return <ErrorMessage error={settings.error} />
  return (
    <div className="mb-3">
      <Checkbox
        label="Receber os alertas por email"
        checked={save.isPending ? save.variables : settings.data.alertEmails}
        disabled={save.isPending}
        onChange={(event) => save.mutate(event.target.checked)}
      />
      <ErrorMessage error={save.error} />
    </div>
  )
}

export function AlertsPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone, role, permissions } = useOrganization()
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
      {role && <EmailChoice />}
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
                  permissions.includes('alerts:manage') && <Button secondary disabled={acknowledge.isPending} onClick={() => acknowledge.mutate(alert.id)}>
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
