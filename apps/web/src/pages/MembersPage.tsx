import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { type Role, useApi, useOrganization } from '../api'
import { Button, Card, Checkbox, ErrorMessage, formValues, Input, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

type Member = { userId: string; name: string; email: string; role: Role; allEntities: boolean }
type Access = { entityId: string; expiresAt: string | null }

const roles: Record<Role, string> = {
  ADMIN: 'Administrador',
  MANAGER: 'Gestor',
  OPERATOR: 'Operador',
  VIEWER: 'Leitor',
}
const roleOptions = Object.entries(roles).map(([value, label]) => (
  <option key={value} value={value}>
    {label}
  </option>
))

export function MembersPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id } = useOrganization()
  const [editing, setEditing] = useState<Member>()
  const members = useQuery({ queryKey: [id, 'members'], queryFn: () => api<Member[]>('/members') })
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
        <Table headers={['Nome', 'Email', 'Função', 'Acesso', '']}>
          {members.data?.map((member) => (
            <tr key={member.userId}>
              <td>{member.name}</td>
              <td>{member.email}</td>
              <td>{roles[member.role]}</td>
              <td>{member.allEntities ? 'Toda a frota' : 'Limitado'}</td>
              <td className="space-x-2 whitespace-nowrap">
                <Button secondary onClick={() => setEditing(member)}>
                  Editar
                </Button>
                <Button secondary onClick={() => confirm(`Remover ${member.name}?`) && remove.mutate(member.userId)}>
                  Remover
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
            {add.isSuccess && <p role="status">Membro adicionado. Recebe um convite por email se ainda não tiver conta.</p>}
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
  const { id } = useOrganization()
  const [allEntities, setAllEntities] = useState(member.allEntities)
  const entities = useEntities()
  const access = useQuery({
    queryKey: [id, 'access', member.userId],
    queryFn: () => api<Access[]>(`/members/${member.userId}/entity-access`),
  })
  const save = useMutation({
    mutationFn: async (form: HTMLFormElement) => {
      const data = new FormData(form)
      await api(`/members/${member.userId}`, { method: 'PATCH', body: { role: data.get('role'), allEntities } })
      if (!allEntities) {
        const body = data.getAll('entity').map((entityId) => {
          const until = data.get(`until-${entityId}`)
          return { entityId, expiresAt: until ? new Date(`${until}`).toISOString() : null }
        })
        await api(`/members/${member.userId}/entity-access`, { method: 'PUT', body })
      }
    },
    onSuccess: async () => {
      await queries.invalidateQueries({ queryKey: [id] })
      close()
    },
  })
  if (!access.data) return <ErrorMessage error={access.error} />

  return (
    <Card title={`Editar ${member.name}`}>
      <form
        className="max-w-xl space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          save.mutate(event.currentTarget)
        }}
      >
        <Select label="Função" name="role" defaultValue={member.role}>
          {roleOptions}
        </Select>
        <Checkbox label="Pode ver toda a frota" checked={allEntities} onChange={(event) => setAllEntities(event.target.checked)} />
        {!allEntities && (
          <fieldset className="space-y-2">
            <legend className="text-sm font-medium">Veículos e ativos visíveis, com data de fim opcional</legend>
            {entities.data?.map((entity) => {
              const current = access.data.find(({ entityId }) => entityId === entity.id)
              return (
                <div key={entity.id} className="flex flex-wrap items-center justify-between gap-2">
                  <Checkbox label={entity.name} name="entity" value={entity.id} defaultChecked={current !== undefined} />
                  <input
                    type="datetime-local"
                    aria-label={`Fim do acesso a ${entity.name}`}
                    name={`until-${entity.id}`}
                    defaultValue={current?.expiresAt ? toLocalInput(current.expiresAt) : ''}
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

/** A datetime-local field uses the browser's own time zone. */
export function toLocalInput(instant: string) {
  const date = new Date(instant)
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
}
