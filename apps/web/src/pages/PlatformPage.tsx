import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useApi } from '../api'
import { Button, Card, ErrorMessage, formValues, Input, Table } from '../ui'

type PlatformOrganization = { id: string; name: string; status: string }

export function PlatformPage() {
  const api = useApi()
  const queries = useQueryClient()
  const organizations = useQuery({
    queryKey: ['platform', 'organizations'],
    queryFn: () => api<PlatformOrganization[]>('/platform/organizations'),
  })
  const create = useMutation({
    mutationFn: ({ name, ...administrator }: Record<string, string>) =>
      api('/platform/organizations', { method: 'POST', body: { name, administrator } }),
    onSuccess: () => queries.invalidateQueries({ queryKey: ['platform'] }),
  })
  return (
    <>
      <Card title="Organizações">
        <Table headers={['Nome', 'Estado']}>
          {organizations.data?.map(({ id, name, status }) => (
            <tr key={id}>
              <td>{name}</td>
              <td>{status === 'ACTIVE' ? 'Ativa' : 'Suspensa'}</td>
            </tr>
          ))}
        </Table>
        <ErrorMessage error={organizations.error} />
      </Card>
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
          <Input label="Email do administrador" name="email" type="email" required />
          <Input label="Nome próprio" name="firstName" required />
          <Input label="Apelido" name="lastName" required />
          <Button type="submit" disabled={create.isPending}>
            Criar
          </Button>
          {create.isSuccess && <p role="status">Organização criada. O administrador recebeu um convite por email.</p>}
          <ErrorMessage error={create.error} />
        </form>
      </Card>
    </>
  )
}
