import { useQuery } from '@tanstack/react-query'

type Health = { status: string; components?: { db?: { status: string } } }

// The backend answers 503 with the same JSON body when a component is down, so the status code is not checked.
async function fetchHealth(): Promise<Health> {
  const response = await fetch('/actuator/health')
  return response.json()
}

export function App() {
  const health = useQuery({ queryKey: ['health'], queryFn: fetchHealth, refetchInterval: 5000, retry: false })

  return (
    <main className="mx-auto max-w-md p-6">
      <h1 className="text-2xl font-semibold">Estado do sistema</h1>
      {health.isPending ? (
        <p className="mt-4">A verificar…</p>
      ) : (
        <dl className="mt-4 space-y-2" aria-live="polite">
          <Status name="Servidor" up={!health.isError} />
          <Status name="Base de dados" up={!health.isError && health.data.components?.db?.status === 'UP'} />
        </dl>
      )}
    </main>
  )
}

function Status({ name, up }: { name: string; up: boolean }) {
  return (
    <div className="flex justify-between rounded border border-slate-300 p-3">
      <dt>{name}</dt>
      <dd className={up ? 'text-green-700' : 'font-semibold text-red-700'}>{up ? 'Disponível' : 'Indisponível'}</dd>
    </div>
  )
}
