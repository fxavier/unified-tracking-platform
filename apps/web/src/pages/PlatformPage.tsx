import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { ApiError, formatTime, fromLocalInput, useApi } from '../api'
import { Button, Card, ErrorMessage, formValues, Input, Problem, Select, Table } from '../ui'

type PlatformOrganization = { id: string; name: string; timeZone: string; status: 'ACTIVE' | 'SUSPENDED'; memberCount: number }

export function PlatformPage() {
  const api = useApi()
  const queries = useQueryClient()
  const organizations = useQuery({
    queryKey: ['platform', 'organizations'],
    queryFn: () => api<PlatformOrganization[]>('/platform/organizations'),
  })
  const [chosen, setChosen] = useState<PlatformOrganization>()
  const [inviting, setInviting] = useState<PlatformOrganization>()
  const suspend = useMutation({
    mutationFn: ({ id, status }: PlatformOrganization) =>
      api(`/platform/organizations/${id}/suspension`, { method: status === 'ACTIVE' ? 'POST' : 'DELETE' }),
    onSuccess: () => queries.invalidateQueries({ queryKey: ['platform'] }),
  })
  const create = useMutation({
    mutationFn: ({ name, ...administrator }: Record<string, string>) =>
      api('/platform/organizations', { method: 'POST', body: { name, administrator } }),
    onSuccess: () => queries.invalidateQueries({ queryKey: ['platform'] }),
  })
  return (
    <>
      <Card title="Organizações">
        <Table headers={['Nome', 'Estado', 'Membros', '']}>
          {organizations.data?.map((organization) => (
            <tr key={organization.id}>
              <td>{organization.name}</td>
              <td>{organization.status === 'ACTIVE' ? 'Ativa' : 'Suspensa'}</td>
              <td>{organization.memberCount}</td>
              <td className="space-x-2">
                <Button secondary onClick={() => setChosen(organization)}>
                  Rastreadores
                </Button>
                {organization.memberCount === 0 && (
                  <Button secondary onClick={() => setInviting(organization)}>
                    Convidar administrador
                  </Button>
                )}
                <Button
                  secondary
                  disabled={suspend.isPending}
                  onClick={() =>
                    (organization.status === 'SUSPENDED' ||
                      confirm(`Suspender ${organization.name} por falta de pagamento? Os membros perdem já o acesso.`)) &&
                    suspend.mutate(organization)
                  }
                >
                  {organization.status === 'ACTIVE' ? 'Suspender' : 'Reativar'}
                </Button>
              </td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={organizations.error ?? suspend.error} />
      </Card>
      {chosen && <Trackers key={chosen.id} organization={chosen} />}
      {inviting && <InviteAdministrator key={inviting.id} organization={inviting} />}
      <PrivacyRequest suspended={organizations.data?.filter(({ status }) => status === 'SUSPENDED') ?? []} />
      <Card title="Nova organização">
        <form
          className="max-w-md space-y-3"
          onSubmit={(event) => {
            event.preventDefault()
            const form = event.currentTarget
            create.mutate(formValues(form), { onSuccess: () => form.reset() })
          }}
        >
          <Input label="Nome da organização" name="name" required maxLength={200} />
          <AdministratorFields />
          <Button type="submit" disabled={create.isPending}>
            Criar
          </Button>
          {create.isSuccess && <p role="status">Organização criada. O administrador recebeu um convite por email e entra quando o aceitar.</p>}
          <ErrorMessage error={create.error} />
        </form>
      </Card>
    </>
  )
}

function AdministratorFields() {
  return (
    <>
      <Input label="Email do administrador" name="email" type="email" required />
      <Input label="Nome próprio" name="firstName" required />
      <Input label="Apelido" name="lastName" required />
    </>
  )
}

function InviteAdministrator({ organization: { id, name } }: { organization: PlatformOrganization }) {
  const api = useApi()
  const invite = useMutation({
    mutationFn: (administrator: Record<string, string>) =>
      api(`/platform/organizations/${id}/administrator`, { method: 'POST', body: administrator }),
  })
  return (
    <Card title={`Convidar o administrador de ${name}`}>
      <p className="mb-3 text-sm">Ainda ninguém aceitou o convite desta organização. Um novo substitui o anterior.</p>
      <form
        className="max-w-md space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          invite.mutate(formValues(event.currentTarget))
        }}
      >
        <AdministratorFields />
        <Button type="submit" disabled={invite.isPending}>
          Convidar
        </Button>
        {invite.isSuccess && <p role="status">Convite enviado por email.</p>}
        <ErrorMessage error={invite.error} />
      </form>
    </Card>
  )
}

function Trackers({ organization: { id, name, timeZone } }: { organization: PlatformOrganization }) {
  const api = useApi()
  const trackers = useQuery({
    queryKey: ['platform', 'trackers', id],
    queryFn: () => api<{ externalId: string; lastReportedAt: string | null }[]>(`/platform/organizations/${id}/trackers`),
  })
  return (
    <Card title={`Rastreadores de ${name}`}>
      <Table headers={['Identificador', 'Última comunicação']}>
        {trackers.data?.map(({ externalId, lastReportedAt }) => (
          <tr key={externalId}>
            <td>{externalId}</td>
            <td>{lastReportedAt ? formatTime(lastReportedAt, timeZone) : 'Nunca comunicou'}</td>
          </tr>
        ))}
      </Table>
      <ErrorMessage error={trackers.error} />
    </Card>
  )
}

function PrivacyRequest({ suspended }: { suspended: PlatformOrganization[] }) {
  const api = useApi()
  const [problem, setProblem] = useState('')
  const request = useMutation({
    mutationFn: ({ organizationId, kind, ...body }: Record<string, string | null>) =>
      kind === 'ERASURE'
        ? api(`/platform/organizations/${organizationId}/erasures`, { method: 'POST', body })
        : api(`/platform/organizations/${organizationId}/exports`, { method: 'POST', body: { ...body, kind } }),
  })
  if (suspended.length === 0) return null
  return (
    <Card title="Pedido de privacidade de uma organização suspensa">
      <p className="mb-3 text-sm">O conteúdo não lhe é mostrado. Uma exportação é enviada por email aos administradores da organização.</p>
      <form
        className="grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-3"
        onSubmit={(event) => {
          event.preventDefault()
          const form = event.currentTarget
          const { from, to, ...values } = formValues(form) as { from: string; to: string; kind: string; entity: string; organizationId: string }
          const erasure = values.kind === 'ERASURE'
          const timeZone = suspended.find(({ id }) => id === values.organizationId)!.timeZone
          const wrong = !erasure && !(from && to) ? 'Uma exportação precisa de início e fim.' : ''
          setProblem(wrong)
          if (!wrong && (!erasure || confirm(`Apagar para sempre os dados de ${values.entity} neste período?`))) {
            request.mutate({ ...values, from: from ? fromLocalInput(from, timeZone) : null, to: to ? fromLocalInput(to, timeZone) : null }, { onSuccess: () => form.reset() })
          }
        }}
      >
        <Select label="Organização" name="organizationId" required>
          {suspended.map(({ id, name }) => (
            <option key={id} value={id}>
              {name}
            </option>
          ))}
        </Select>
        <Input label="Nome ou matrícula exata" name="entity" required maxLength={120} />
        <Select label="Pedido" name="kind">
          <option value="TRIPS">Exportar viagens (até 31 dias)</option>
          <option value="HISTORY">Exportar posições (até 7 dias)</option>
          <option value="ERASURE">Apagar (sem datas: tudo)</option>
        </Select>
        <Input label="De" name="from" type="datetime-local" />
        <Input label="Até" name="to" type="datetime-local" />
        <Button type="submit" disabled={request.isPending}>
          Executar
        </Button>
      </form>
      {problem && <Problem>{problem}</Problem>}
      {request.isSuccess && <p role="status">Pedido executado.</p>}
      {request.error instanceof ApiError && request.error.status === 404 ? (
        <Problem>Nenhum veículo ou ativo tem este nome ou matrícula.</Problem>
      ) : (
        <ErrorMessage error={request.error} />
      )}
    </Card>
  )
}
