import { useInfiniteQuery } from '@tanstack/react-query'
import { formatTime, type Page, useApi, useOrganization } from '../api'
import { purposes } from '../purpose'
import { Button, Card, ErrorMessage, Table } from '../ui'
import { useEntities } from './FleetPage'
import { useMembers } from './MembersPage'

type AuditEvent = {
  id: string
  actorId: string | null
  action: string
  entityId: string | null
  from: string | null
  to: string | null
  purpose: string | null
  occurredAt: string
  staffName: string | null
  memberName: string | null
}

export const actions: Record<string, string> = {
  ORGANIZATION_CREATED: 'Organização criada',
  ORGANIZATION_SUSPENDED: 'Organização suspensa',
  ORGANIZATION_REACTIVATED: 'Organização reativada',
  ORGANIZATION_UPDATED: 'Organização alterada',
  REAPPLIED_ORGANIZATION: 'Base de dados restaurada: suspensão e conservação repostas',
  REAPPLIED_MEMBER: 'Base de dados restaurada: acesso de um membro reposto',
  REAPPLIED_SUPPORT: 'Base de dados restaurada: acesso de suporte terminado de novo',
  REAPPLIED_ERASURE: 'Base de dados restaurada: dados apagados de novo',
  REAPPLIED_ENTITY: 'Base de dados restaurada: veículo ou ativo arquivado ou eliminado de novo',
  REAPPLIED_SOURCE: 'Base de dados restaurada: rastreador revogado de novo',
  REAPPLIED_ASSIGNMENT: 'Base de dados restaurada: rastreador desassociado de novo',
  REAPPLIED_GEOFENCE: 'Base de dados restaurada: geocerca eliminada de novo',
  ORGANIZATION_ACCESS_REFUSED: 'Acesso a outra organização recusado',
  ENTITY_CREATED: 'Veículo ou ativo criado',
  ENTITY_UPDATED: 'Veículo ou ativo alterado',
  ENTITY_ARCHIVED: 'Veículo ou ativo arquivado',
  ENTITY_UNARCHIVED: 'Veículo ou ativo desarquivado',
  SOURCE_REGISTERED: 'Rastreador registado',
  SOURCE_REVOKED: 'Rastreador revogado',
  SOURCE_ASSIGNED: 'Rastreador associado',
  SOURCE_UNASSIGNED: 'Rastreador desassociado',
  MEMBER_ADDED: 'Membro adicionado',
  MEMBER_INVITED: 'Membro convidado',
  INVITATION_ACCEPTED: 'Convite aceite',
  INVITATION_REFUSED: 'Convite recusado',
  INVITATION_WITHDRAWN: 'Convite retirado',
  MEMBER_CHANGED: 'Membro alterado',
  MEMBER_REMOVED: 'Membro removido',
  MEMBER_ACCESS_CHANGED: 'Acesso de um membro alterado',
  HISTORY_VIEWED: 'Histórico consultado',
  TRIPS_VIEWED: 'Viagens consultadas',
  HISTORY_EXPORTED: 'Histórico exportado',
  TRIPS_EXPORTED: 'Viagens exportadas',
  GEOFENCE_CREATED: 'Geocerca criada',
  GEOFENCE_UPDATED: 'Geocerca alterada',
  GEOFENCE_DELETED: 'Geocerca eliminada',
  DATA_ERASED: 'Dados de localização apagados',
  ENTITY_DELETED: 'Veículo ou ativo eliminado',
  SUPPORT_ACCESS_GRANTED: 'Acesso de apoio concedido',
  SUPPORT_ACCESS_ENDED: 'Acesso de apoio terminado',
  MAP_VIEWED: 'Mapa consultado',
  ALERTS_VIEWED: 'Alertas consultados',
  FLEET_VIEWED: 'Frota e rastreadores consultados',
  GEOFENCES_VIEWED: 'Geocercas e passagens consultadas',
  NOT_FOUND: 'Pedido de um registo inexistente',
}

export function AuditPage() {
  const api = useApi()
  const { id, timeZone } = useOrganization()
  const members = useMembers()
  // Something deleted has no name any more and shows as its identifier.
  const names = new Map([
    ...(members.data ?? []).map(({ userId, name }) => [userId, name] as const),
    ...(useEntities().data ?? []).map(({ id, name }) => [id, name] as const),
  ])
  const person = ({ actorId, staffName, memberName }: AuditEvent) => {
    if (!actorId) return null
    const current = names.get(actorId)
    const name = staffName ? `${staffName} (UTP)` : current || memberName
    if (name && current) return name
    // People choose their own name, so for anyone who is not a member now it does not prove who it was.
    return (
      <>
        {name ?? (members.data && 'Nome desconhecido')}
        <details className="text-xs text-slate-600">
          <summary className="cursor-pointer whitespace-nowrap py-1">ID {actorId.slice(0, 8)}…</summary>
          <span className="break-all">{actorId}</span>
        </details>
      </>
    )
  }
  const events = useInfiniteQuery({
    queryKey: [id, 'audit'],
    queryFn: ({ pageParam }) => api<Page<AuditEvent>>(`/audit-events${pageParam ? `?cursor=${pageParam}` : ''}`),
    initialPageParam: '',
    getNextPageParam: (page) => page.next,
  })
  return (
    <Card title="Auditoria">
      <Table headers={['Data', 'Ação', 'Pessoa', 'Registo', 'Período', 'Finalidade']}>
        {events.data?.pages.flatMap(({ items }) =>
          items.map((event) => (
            <tr key={event.id}>
              <td>{formatTime(event.occurredAt, timeZone)}</td>
              <td>{actions[event.action] ?? event.action}</td>
              <td>{person(event)}</td>
              <td>{event.entityId && (names.get(event.entityId) ?? event.entityId)}</td>
              <td>{event.from && event.to && `${formatTime(event.from, timeZone)} a ${formatTime(event.to, timeZone)}`}</td>
              <td>{event.purpose && purposes[event.purpose]}</td>
            </tr>
          )),
        )}
      </Table>
      {events.hasNextPage && <Button secondary onClick={() => void events.fetchNextPage()}>Ver mais</Button>}
      <ErrorMessage error={events.error ?? members.error} />
    </Card>
  )
}
