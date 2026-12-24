import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi, useOrganization } from '../api'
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
  )
}
