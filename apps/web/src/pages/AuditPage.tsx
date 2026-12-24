import { useInfiniteQuery } from '@tanstack/react-query'
import { formatTime, type Page, useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, Table } from '../ui'

type AuditEvent = { id: string; actorId: string | null; action: string; entityId: string | null; occurredAt: string }

export const actions: Record<string, string> = {
  ORGANIZATION_CREATED: 'Organização criada',
  ORGANIZATION_UPDATED: 'Organização alterada',
  ORGANIZATION_ACCESS_REFUSED: 'Acesso a outra organização recusado',
  ENTITY_CREATED: 'Veículo ou ativo criado',
  ENTITY_UPDATED: 'Veículo ou ativo alterado',
  ENTITY_ARCHIVED: 'Veículo ou ativo arquivado',
  SOURCE_REGISTERED: 'Rastreador registado',
  SOURCE_REVOKED: 'Rastreador revogado',
  SOURCE_ASSIGNED: 'Rastreador associado',
  SOURCE_UNASSIGNED: 'Rastreador desassociado',
  MEMBER_ADDED: 'Membro adicionado',
  MEMBER_CHANGED: 'Membro alterado',
  MEMBER_REMOVED: 'Membro removido',
  MEMBER_ACCESS_CHANGED: 'Acesso de um membro alterado',
  NOT_FOUND: 'Pedido de um registo inexistente',
}

export function AuditPage() {
  const api = useApi()
  const { id, timeZone } = useOrganization()
  const events = useInfiniteQuery({
    queryKey: [id, 'audit'],
    queryFn: ({ pageParam }) => api<Page<AuditEvent>>(`/audit-events${pageParam ? `?cursor=${pageParam}` : ''}`),
    initialPageParam: '',
    getNextPageParam: (page) => page.next,
  })
  return (
    <Card title="Auditoria">
      <Table headers={['Data', 'Ação', 'Pessoa', 'Registo']}>
        {events.data?.pages.flatMap(({ items }) =>
          items.map((event) => (
            <tr key={event.id}>
              <td>{formatTime(event.occurredAt, timeZone)}</td>
              <td>{actions[event.action] ?? event.action}</td>
              <td>{event.actorId}</td>
              <td>{event.entityId}</td>
            </tr>
          )),
        )}
      </Table>
      {events.hasNextPage && <Button secondary onClick={() => void events.fetchNextPage()}>Ver mais</Button>}
      <ErrorMessage error={events.error} />
    </Card>
  )
}
