import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { formatTime, fromLocalInput, type Role, roles, toLocalInput, useApi, useOrganization } from '../api'
import { Button, Card, Checkbox, ErrorMessage, formValues, Input, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

export type Member = {
  userId: string
  name: string
  email: string
  role: Role
  allEntities: boolean
  alertEmails: boolean
  /** null for a member; someone invited shows what the administrator typed */
  invitedUntil: string | null
}
type Access = { entityId: string; expiresAt: string | null }

/** What the server does for a member who has chosen nothing. */
const getsEmailsByDefault = (role: Role) => role === 'ADMIN' || role === 'MANAGER'
const roleOptions = Object.entries(roles).map(([value, label]) => (
  <option key={value} value={value}>
    {label}
  </option>
))

export function useMembers() {
  const api = useApi()
  const { id } = useOrganization()
  return useQuery({ queryKey: [id, 'members'], queryFn: () => api<Member[]>('/members') })
}

export function MembersPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone } = useOrganization()
  const [editing, setEditing] = useState<Member>()
  const members = useMembers()
  const refresh = () => queries.invalidateQueries({ queryKey: [id] })
  const add = useMutation({
    mutationFn: (values: Record<string, string>) =>
      api('/members', { method: 'POST', body: { ...values, allEntities: values.allEntities === 'on' } }),
    onSuccess: refresh,
  })
  const remove = useMutation({
    mutationFn: (userId: string) => api(`/members/${userId}`, { method: 'DELETE' }),
    onSuccess: refresh,
  })

  return (
    <>
      <Card title="Membros">
        <Table headers={['Nome', 'Email', 'Função', 'Acesso', 'Alertas por email', '']}>
          {members.data?.map((member) => (
            <tr key={member.userId}>
              <td>
                {member.name}
                {member.invitedUntil && (
                  <span className="block text-xs text-slate-600">
                    {Date.parse(member.invitedUntil) > Date.now()
                      ? `Convite por aceitar, até ${formatTime(member.invitedUntil, timeZone)}`
                      : 'O convite expirou. Convide de novo para o reenviar.'}
                  </span>
                )}
              </td>
              <td>{member.email}</td>
              <td>{roles[member.role]}</td>
              <td>{member.allEntities ? 'Toda a frota' : 'Limitado'}</td>
              <td>{member.alertEmails ? 'Sim' : 'Não'}</td>
              <td className="space-x-2 whitespace-nowrap">
                <Button secondary onClick={() => setEditing(member)}>
                  Editar
                </Button>
                <Button
                  secondary
                  onClick={() =>
                    confirm(member.invitedUntil ? `Retirar o convite a ${member.name}?` : `Remover ${member.name}?`) && remove.mutate(member.userId)
                  }
                >
                  {member.invitedUntil ? 'Retirar convite' : 'Remover'}
                </Button>
              </td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={members.error ?? remove.error} />
      </Card>
      {editing ? (
        <EditMember key={editing.userId} member={editing} close={() => setEditing(undefined)} />
      ) : (
        members.data && <Card title="Novo membro">
          <form
            className="max-w-md space-y-3"
            onSubmit={(event) => {
              event.preventDefault()
              const form = event.currentTarget
              add.mutate(formValues(form), { onSuccess: () => form.reset() })
            }}
          >
            <Input label="Email" name="email" type="email" required />
            <Input label="Nome próprio" name="firstName" required />
            <Input label="Apelido" name="lastName" required />
            <Select label="Função" name="role" defaultValue="VIEWER">
              {roleOptions}
            </Select>
            <Checkbox label="Pode ver toda a frota" name="allEntities" />
            <Button type="submit" disabled={add.isPending}>
              Convidar
            </Button>
            {add.isSuccess && <p role="status">Convite enviado por email. A pessoa passa a ser membro quando o aceitar.</p>}
            <ErrorMessage error={add.error} />
          </form>
        </Card>
      )}
    </>
  )
}

function EditMember({ member, close }: { member: Member; close: () => void }) {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone } = useOrganization()
  const [allEntities, setAllEntities] = useState(member.allEntities)
  const [role, setRole] = useState(member.role)
  // Undefined until the person changes the box: only then is it sent, so that the role's default keeps applying.
  const [alertEmails, setAlertEmails] = useState<boolean>()
  // The API tells only what applies now. Differing from the default proves a choice, which outlasts a change of role.
  const chosenBefore = member.role !== 'VIEWER' && member.alertEmails !== getsEmailsByDefault(member.role)
  const keeps = role === member.role || chosenBefore
  const entities = useEntities()
  const access = useQuery({
    queryKey: [id, 'access', member.userId],
    queryFn: () => api<Access[]>(`/members/${member.userId}/entity-access`),
  })
  const save = useMutation({
    mutationFn: async (form: HTMLFormElement) => {
      const data = new FormData(form)
      await api(`/members/${member.userId}`, { method: 'PATCH', body: { role, allEntities, alertEmails: role === 'VIEWER' ? null : (alertEmails ?? null) } })
      if (!allEntities) {
        const body = data.getAll('entity').map((entityId) => {
          const until = data.get(`until-${entityId}`)
          return { entityId, expiresAt: until ? fromLocalInput(String(until), timeZone) : null }
        })
        await api(`/members/${member.userId}/entity-access`, { method: 'PUT', body })
      }
    },
    onSuccess: async () => {
      await queries.invalidateQueries({ queryKey: [id] })
      close()
    },
  })
  // Saving without the list of entities would take away every grant.
  if (!access.data || !entities.data) return <ErrorMessage error={access.error ?? entities.error} />

  return (
    <Card title={`Editar ${member.name}`}>
      <form
        className="max-w-xl space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          save.mutate(event.currentTarget)
        }}
      >
        <Select label="Função" value={role} onChange={(event) => setRole(event.target.value as Role)}>
          {roleOptions}
        </Select>
        {role !== 'VIEWER' && (
          <Checkbox
            label="Recebe os alertas por email"
            checked={alertEmails ?? (keeps ? member.alertEmails : getsEmailsByDefault(role))}
            onChange={(event) => setAlertEmails(event.target.checked)}
          />
        )}
        {role !== 'VIEWER' && alertEmails === undefined && !keeps && (
          <p className="text-sm">Se os emails já tiverem sido escolhidos para este membro, essa escolha mantém-se.</p>
        )}
        <Checkbox label="Pode ver toda a frota" checked={allEntities} onChange={(event) => setAllEntities(event.target.checked)} />
        {!allEntities && (
          <fieldset className="space-y-2">
            <legend className="text-sm font-medium">Veículos e ativos visíveis, com data de fim opcional</legend>
            {entities.data.map((entity) => {
              const current = access.data.find(({ entityId }) => entityId === entity.id)
              return (
                <div key={entity.id} className="flex flex-wrap items-center justify-between gap-2">
                  <Checkbox label={entity.name} name="entity" value={entity.id} defaultChecked={current !== undefined} />
                  <input
                    type="datetime-local"
                    aria-label={`Fim do acesso a ${entity.name}`}
                    name={`until-${entity.id}`}
                    defaultValue={current?.expiresAt ? toLocalInput(current.expiresAt, timeZone) : ''}
                    className="rounded border border-slate-400 px-2 py-1 text-sm"
                  />
                </div>
              )
            })}
          </fieldset>
        )}
        <div className="flex gap-2">
          <Button type="submit" disabled={save.isPending}>
            Guardar
          </Button>
          <Button secondary onClick={close}>
            Cancelar
          </Button>
        </div>
        <ErrorMessage error={save.error} />
      </form>
    </Card>
  )
}
