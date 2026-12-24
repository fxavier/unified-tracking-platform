import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { ApiError, formatTime, fromLocalInput, useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, formValues, Input, Problem, Select, Table } from '../ui'
import { useEntities } from './FleetPage'

type Erasure = { id: string; entityId: string; from: string; to: string; requestedAt: string; completedAt: string | null }

export function PrivacyPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id: organizationId, timeZone } = useOrganization()
  const entities = useEntities()
  const names = new Map(entities.data?.map(({ id, name }) => [id, name]))
  const [problem, setProblem] = useState('')
  const erasures = useQuery({
    queryKey: [organizationId, 'erasures'],
    queryFn: () => api<Erasure[]>('/erasures'),
    // Only while something is still being erased.
    refetchInterval: ({ state }) => (state.data?.some(({ completedAt }) => !completedAt) ? 5000 : false),
  })
  const refresh = () => queries.invalidateQueries({ queryKey: [organizationId] })
  const erase = useMutation({
    mutationFn: ({ entityId, ...period }: { entityId: string; from: string | null; to: string | null }) =>
      api(`/entities/${entityId}/erasure`, { method: 'POST', body: period }),
    onSuccess: refresh,
  })
  const remove = useMutation({ mutationFn: (id: string) => api(`/entities/${id}`, { method: 'DELETE' }), onSuccess: refresh })

  return (
    <>
      <Card title="Apagar dados de localização">
        <p className="mb-3 text-sm">
          Apaga posições, passagens, alertas e exportações do período. Não pode ser desfeito, e os dados não voltam mesmo que o rastreador os envie de novo.
        </p>
        <form
          className="grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-4"
          onSubmit={(event) => {
            event.preventDefault()
            const form = event.currentTarget
            const { entityId, from, to } = formValues(form) as { entityId: string; from: string; to: string }
            const period = { from: from ? fromLocalInput(from, timeZone) : null, to: to ? fromLocalInput(to, timeZone) : null }
            const end = period.to ? Date.parse(period.to) : Date.now()
            const wrong =
              end > Date.now() ? 'O fim não pode estar no futuro.' : period.from && Date.parse(period.from) >= end ? 'O fim tem de ser depois do início.' : ''
            setProblem(wrong)
            const range = `${from ? `de ${formatTime(period.from!, timeZone)}` : 'desde o início'} ${to ? `até ${formatTime(period.to!, timeZone)}` : 'até agora'}`
            if (!wrong && confirm(`Apagar para sempre os dados de ${names.get(entityId)} ${range}?`)) {
              erase.mutate({ entityId, ...period }, { onSuccess: () => form.reset() })
            }
          }}
        >
          <Select label="Veículo ou ativo" name="entityId" required>
            {entities.data?.map(({ id, name, status }) => (
              <option key={id} value={id}>
                {name}
                {status === 'ARCHIVED' && ' (arquivado)'}
              </option>
            ))}
          </Select>
          <Input label="De (vazio: desde o início)" name="from" type="datetime-local" />
          <Input label="Até (vazio: até agora)" name="to" type="datetime-local" />
          <Button type="submit" disabled={erase.isPending || !entities.data}>
            Apagar
          </Button>
        </form>
        {problem && <Problem>{problem}</Problem>}
        <ErrorMessage error={erase.error} />
      </Card>
      <Card title="Pedidos">
        <Table headers={['Pedido em', 'Veículo ou ativo', 'Período', 'Estado']}>
          {erasures.data?.map((erasure) => (
            <tr key={erasure.id}>
              <td>{formatTime(erasure.requestedAt, timeZone)}</td>
              <td>{names.get(erasure.entityId) ?? `Eliminado (${erasure.entityId})`}</td>
              <td>
                {Date.parse(erasure.from) === 0 ? 'Desde o início' : formatTime(erasure.from, timeZone)} a {formatTime(erasure.to, timeZone)}
              </td>
              <td>{erasure.completedAt ? `Concluído em ${formatTime(erasure.completedAt, timeZone)}` : 'Em curso: falta apagar a cópia do recetor'}</td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={erasures.error} />
      </Card>
      <Card title="Eliminar um veículo ou ativo arquivado">
        <Table headers={['Nome', '']}>
          {entities.data
            ?.filter(({ status }) => status === 'ARCHIVED')
            .map(({ id, name }) => (
              <tr key={id}>
                <td>{name}</td>
                <td>
                  <Button secondary onClick={() => confirm(`Eliminar ${name} para sempre?`) && remove.mutate(id)}>
                    Eliminar
                  </Button>
                </td>
              </tr>
            ))}
        </Table>
        {remove.error instanceof ApiError && remove.error.status === 409 ? (
          <Problem>Apague primeiro todos os dados de localização deste veículo ou ativo.</Problem>
        ) : (
          <ErrorMessage error={remove.error} />
        )}
      </Card>
    </>
  )
}
