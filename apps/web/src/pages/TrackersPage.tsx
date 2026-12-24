import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { formatTime, fromLocalInput, useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, formValues, Input, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

type Source = {
  id: string
  externalId: string
  model: string | null
  status: 'ACTIVE' | 'REVOKED'
  assignmentId: string | null
  entityId: string | null
  entityName: string | null
  assignedFrom: string | null
}

export function TrackersPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone, permissions } = useOrganization()
  const canManage = permissions.includes('fleet:manage')
  const sources = useQuery({ queryKey: [id, 'sources'], queryFn: () => api<Source[]>('/sources') })
  const entities = useEntities()
  const change = useMutation({
    mutationFn: ({ path, body }: { path: string; body?: object }) => api(path, { method: 'POST', body }),
    onSuccess: () => queries.invalidateQueries({ queryKey: [id] }),
  })
  const free = entities.data?.filter(
    (entity) => entity.status === 'ACTIVE' && !sources.data?.some(({ entityId }) => entityId === entity.id),
  )

  return (
    <>
      <Card title="Rastreadores">
        <Table headers={['Identificador', 'Modelo', 'Associado a', 'Desde', '']}>
          {sources.data?.map((source) => (
            <tr key={source.id}>
              <td>{source.externalId}</td>
              <td>{source.model}</td>
              <td>{source.status === 'REVOKED' ? 'Revogado' : source.entityName}</td>
              <td>{source.assignedFrom && formatTime(source.assignedFrom, timeZone)}</td>
              <td className="space-x-2 whitespace-nowrap">
                {canManage && source.assignmentId && (
                  <Button
                    secondary
                    onClick={() => change.mutate({ path: `/sources/${source.id}/assignments/${source.assignmentId}/end`, body: {} })}
                  >
                    Desassociar
                  </Button>
                )}
                {canManage && source.status === 'ACTIVE' && (
                  <Button
                    secondary
                    onClick={() =>
                      confirm(`Revogar ${source.externalId}? As suas posições deixarão de ser aceites.`) &&
                      change.mutate({ path: `/sources/${source.id}/revoke` })
                    }
                  >
                    Revogar
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={sources.error ?? change.error} />
      </Card>
      {/* Saving before the first list arrives would leave that older list on screen. */}
      {canManage && sources.data && entities.data && (
        <div className="grid gap-4 md:grid-cols-2">
          <Card title="Registar rastreador">
            <form
              className="space-y-3"
              onSubmit={(event) => {
                event.preventDefault()
                const form = event.currentTarget
                const { externalId, model } = formValues(form)
                change.mutate({ path: '/sources', body: { externalId, model: model || null } }, { onSuccess: () => form.reset() })
              }}
            >
              <Input label="Identificador (IMEI)" name="externalId" required pattern="[A-Za-z0-9._\-]{4,64}" />
              <Input label="Modelo do rastreador" name="model" maxLength={80} />
              <Button type="submit">Registar</Button>
            </form>
          </Card>
          <Card title="Associar rastreador">
            <form
              className="space-y-3"
              onSubmit={(event) => {
                event.preventDefault()
                const form = event.currentTarget
                const { sourceId, entityId, from } = formValues(form)
                const body = { entityId, from: from ? fromLocalInput(from, timeZone) : null }
                // Emptied, so that a past date is not used again for the next tracker.
                change.mutate({ path: `/sources/${sourceId}/assignments`, body }, { onSuccess: () => form.reset() })
              }}
            >
              <Select label="Rastreador" name="sourceId" required>
                {sources.data
                  ?.filter(({ status, assignmentId }) => status === 'ACTIVE' && !assignmentId)
                  .map((source) => (
                    <option key={source.id} value={source.id}>
                      {source.externalId}
                    </option>
                  ))}
              </Select>
              <Select label="Veículo ou ativo" name="entityId" required>
                {free?.map((entity) => (
                  <option key={entity.id} value={entity.id}>
                    {entity.name}
                  </option>
                ))}
              </Select>
              <Input label="Desde (vazio: agora)" name="from" type="datetime-local" />
              <Button type="submit">Associar</Button>
            </form>
          </Card>
        </div>
      )}
    </>
  )
}
