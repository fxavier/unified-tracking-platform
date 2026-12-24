import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, formValues, Input, Select, Table } from '../ui'

export type Entity = {
  id: string
  type: 'VEHICLE' | 'ASSET'
  name: string
  status: 'ACTIVE' | 'ARCHIVED'
  speedLimitKmh: number | null
  offlineAfterMinutes: number | null
  vehicle: { plate: string; make: string | null; model: string | null } | null
}

export function useEntities() {
  const api = useApi()
  const { id } = useOrganization()
  return useQuery({ queryKey: [id, 'entities'], queryFn: () => api<Entity[]>('/entities') })
}

function toBody({ name, speedLimitKmh, offlineAfterHours, plate, make, model }: Record<string, string>) {
  return {
    name,
    speedLimitKmh: speedLimitKmh ? Number(speedLimitKmh) : null,
    offlineAfterMinutes: offlineAfterHours ? Math.round(Number(offlineAfterHours) * 60) : null,
    vehicle: plate === undefined ? null : { plate, make: make || null, model: model || null },
  }
}

export function FleetPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id: organizationId, permissions } = useOrganization()
  const canManage = permissions.includes('fleet:manage')
  const entities = useEntities()
  const [editing, setEditing] = useState<Entity>()
  const [type, setType] = useState<Entity['type']>('VEHICLE')
  const refresh = () => queries.invalidateQueries({ queryKey: [organizationId] })
  const save = useMutation({
    mutationFn: (values: Record<string, string>) =>
      editing
        ? api(`/entities/${editing.id}`, { method: 'PUT', body: toBody(values) })
        : api('/entities', { method: 'POST', body: toBody(values) }),
    onSuccess: () => {
      setEditing(undefined)
      return refresh()
    },
  })
  const change = useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'archive' | 'unarchive' }) => api(`/entities/${id}/${action}`, { method: 'POST' }),
    onSuccess: refresh,
  })
  const formType = editing?.type ?? type

  return (
    <>
      <Card title="Veículos e ativos">
        <Table headers={['Nome', 'Tipo', 'Matrícula', 'Limite (km/h)', 'Estado', '']}>
          {entities.data?.map((entity) => (
            <tr key={entity.id}>
              <td>{entity.name}</td>
              <td>{entity.type === 'VEHICLE' ? 'Veículo' : 'Ativo'}</td>
              <td>{entity.vehicle?.plate}</td>
              <td>{entity.speedLimitKmh}</td>
              <td>{entity.status === 'ACTIVE' ? 'Em uso' : 'Arquivado'}</td>
              <td className="space-x-2 whitespace-nowrap">
                {canManage && entity.status === 'ACTIVE' && (
                  <>
                    <Button secondary onClick={() => setEditing(entity)}>
                      Editar
                    </Button>
                    <Button
                      secondary
                      onClick={() =>
                        confirm(`Arquivar ${entity.name}? O rastreador será desassociado.`) && change.mutate({ id: entity.id, action: 'archive' })
                      }
                    >
                      Arquivar
                    </Button>
                  </>
                )}
                {canManage && entity.status === 'ARCHIVED' && (
                  <Button
                    secondary
                    disabled={change.isPending}
                    onClick={() =>
                      confirm(`Desarquivar ${entity.name}? Volta sem rastreador: associe um na página Rastreadores. As suas geocercas mantêm-se.`) &&
                      change.mutate({ id: entity.id, action: 'unarchive' })
                    }
                  >
                    Desarquivar
                  </Button>
                )}
              </td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={entities.error ?? change.error} />
      </Card>
      {/* Saving before the first list arrives would leave that older list on screen. */}
      {canManage && entities.data && (
        <Card title={editing ? `Editar ${editing.name}` : 'Novo veículo ou ativo'}>
          <form
            key={editing?.id ?? 'new'}
            className="max-w-md space-y-3"
            onSubmit={(event) => {
              event.preventDefault()
              const form = event.currentTarget
              save.mutate(formValues(form), { onSuccess: () => form.reset() })
            }}
          >
            {!editing && (
              <Select label="Tipo" value={type} onChange={(event) => setType(event.target.value as Entity['type'])}>
                <option value="VEHICLE">Veículo</option>
                <option value="ASSET">Ativo (gerador, contentor, atrelado…)</option>
              </Select>
            )}
            <Input label="Nome" name="name" defaultValue={editing?.name} required maxLength={120} />
            {formType === 'VEHICLE' && (
              <>
                <Input label="Matrícula" name="plate" defaultValue={editing?.vehicle?.plate} required maxLength={20} />
                <Input label="Marca" name="make" defaultValue={editing?.vehicle?.make ?? ''} maxLength={60} />
                <Input label="Modelo" name="model" defaultValue={editing?.vehicle?.model ?? ''} maxLength={60} />
              </>
            )}
            <Input label="Limite de velocidade (km/h)" name="speedLimitKmh" type="number" min={1} defaultValue={editing?.speedLimitKmh ?? ''} />
            <Input
              label="Alertar se não comunicar durante (horas). Vazio: 2 com a ignição ligada, 24 desligada"
              name="offlineAfterHours"
              type="number"
              min={0.25}
              max={720}
              step={0.25}
              defaultValue={editing?.offlineAfterMinutes ? editing.offlineAfterMinutes / 60 : ''}
            />
            <div className="flex gap-2">
              <Button type="submit" disabled={save.isPending}>
                Guardar
              </Button>
              {editing && (
                <Button secondary onClick={() => setEditing(undefined)}>
                  Cancelar
                </Button>
              )}
            </div>
            <ErrorMessage error={save.error} />
          </form>
        </Card>
      )}
    </>
  )
}
