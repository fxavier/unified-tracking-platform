import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { formatTime, useApi, useOrganization } from '../api'
import { Button, Card, ErrorMessage, formValues, Input } from '../ui'

type Settings = { name: string; timeZone: string; retentionDays: number }

export function OrganizationPage() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, permissions } = useOrganization()
  const settings = useQuery({ queryKey: [id, 'organization'], queryFn: () => api<Settings>('/organization') })
  const save = useMutation({
    mutationFn: (body: object) => api('/organization', { method: 'PATCH', body }),
    onSuccess: () => queries.invalidateQueries(),
  })

  if (!settings.data) return <ErrorMessage error={settings.error} />
  const { name, timeZone, retentionDays } = settings.data
  return (
    <>
    <Card title="Organização">
      <form
        className="max-w-md space-y-3"
        onSubmit={(event) => {
          event.preventDefault()
          save.mutate(formValues(event.currentTarget))
        }}
      >
        <fieldset disabled={!permissions.includes('organization:update')} className="space-y-3">
          <Input label="Nome" name="name" defaultValue={name} required maxLength={200} />
          <Input label="Fuso horário" name="timeZone" defaultValue={timeZone} required list="time-zones" />
          <datalist id="time-zones">
            {Intl.supportedValuesOf('timeZone').map((zone) => (
              <option key={zone}>{zone}</option>
            ))}
          </datalist>
          <Input label="Dias de retenção (30 a 365)" name="retentionDays" type="number" min={30} max={365} defaultValue={retentionDays} required />
          <Button type="submit" disabled={save.isPending}>
            Guardar
          </Button>
        </fieldset>
        {save.isSuccess && <p role="status">Guardado.</p>}
        <ErrorMessage error={save.error} />
      </form>
    </Card>
    {permissions.includes('organization:update') && <SupportAccess />}
    </>
  )
}

function SupportAccess() {
  const api = useApi()
  const queries = useQueryClient()
  const { id, timeZone } = useOrganization()
  const queryKey = [id, 'support-access']
  const access = useQuery({ queryKey, queryFn: () => api<{ until: string | null }>('/support-access') })
  const change = useMutation({
    mutationFn: (method: 'POST' | 'DELETE') => api('/support-access', { method }),
    onSettled: () => queries.invalidateQueries({ queryKey }),
  })
  const until = access.data?.until
  return (
    <Card title="Acesso de apoio">
      <p className="mb-3 text-sm">
        A equipa do UTP não vê onde estão os seus veículos. Se precisar de ajuda, pode deixá-la consultar o mapa, o histórico e os alertas durante 24
        horas. Não pode alterar nem exportar nada, e tudo o que abrir fica na auditoria.
      </p>
      {access.data && (
        <div className="flex flex-wrap items-center gap-3">
          {until && <p role="status">A equipa do UTP tem acesso até {formatTime(until, timeZone)}.</p>}
          <Button secondary={!!until} disabled={change.isPending} onClick={() => change.mutate(until ? 'DELETE' : 'POST')}>
            {until ? 'Terminar o acesso agora' : 'Conceder acesso por 24 horas'}
          </Button>
        </div>
      )}
      <ErrorMessage error={access.error ?? change.error} />
    </Card>
  )
}
