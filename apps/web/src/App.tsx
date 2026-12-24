import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { type ReactNode, useEffect, useState, useSyncExternalStore } from 'react'
import { useAuth } from 'react-oidc-context'
import { type Invitation, type Me, OrganizationContext, roles, useApi } from './api'
import { AlertsPage } from './pages/AlertsPage'
import { AuditPage } from './pages/AuditPage'
import { FleetPage } from './pages/FleetPage'
import { GeofencesPage } from './pages/GeofencesPage'
import { HistoryPage } from './pages/HistoryPage'
import { MapPage } from './pages/MapPage'
import { MembersPage } from './pages/MembersPage'
import { OrganizationPage } from './pages/OrganizationPage'
import { PlatformPage } from './pages/PlatformPage'
import { PrivacyPage } from './pages/PrivacyPage'
import { TrackersPage } from './pages/TrackersPage'
import { PurposeContext } from './purpose'
import { Button, Card, ErrorMessage, Select } from './ui'

type Entry = { path: string; label: string; permission: string; page: ReactNode }

const pages: Entry[] = [
  { path: '#/map', label: 'Mapa', permission: 'tracking:read', page: <MapPage /> },
  { path: '#/history', label: 'Histórico', permission: 'tracking:read_history', page: <HistoryPage /> },
  { path: '#/alerts', label: 'Alertas', permission: 'alerts:read', page: <AlertsPage /> },
  { path: '#/geofences', label: 'Geocercas', permission: 'geofence:read', page: <GeofencesPage /> },
  { path: '#/fleet', label: 'Frota', permission: 'fleet:read', page: <FleetPage /> },
  { path: '#/trackers', label: 'Rastreadores', permission: 'fleet:read', page: <TrackersPage /> },
  { path: '#/members', label: 'Membros', permission: 'members:manage', page: <MembersPage /> },
  { path: '#/organization', label: 'Organização', permission: 'organization:read', page: <OrganizationPage /> },
  { path: '#/privacy', label: 'Privacidade', permission: 'privacy:manage', page: <PrivacyPage /> },
  { path: '#/audit', label: 'Auditoria', permission: 'audit:read', page: <AuditPage /> },
]

function useHash() {
  return useSyncExternalStore(
    (changed) => {
      addEventListener('hashchange', changed)
      return () => removeEventListener('hashchange', changed)
    },
    () => location.hash,
  )
}

/** The organization whose invitation the person followed, which ends the link, and the key that some links carry. */
function followedInvitation() {
  const link = new URLSearchParams(location.search)
  const id = link.get('invitation') ?? ''
  return /^[0-9a-f-]{36}$/i.test(id) ? { id, key: link.get('key') } : null
}

export function App() {
  const auth = useAuth()
  const signedOut = !auth.isLoading && !auth.isAuthenticated && !auth.activeNavigator && !auth.error

  useEffect(() => {
    // As state, which stays in this browser: url_state would send the key along in an address.
    if (signedOut) void auth.signinRedirect({ state: (followedInvitation() ? location.search : '') + location.hash })
  }, [signedOut, auth])

  if (auth.error && !auth.isAuthenticated) {
    return (
      <Message>
        <p role="alert">Não foi possível iniciar a sessão.</p>
        <Button onClick={() => void auth.signinRedirect()}>Tentar novamente</Button>
      </Message>
    )
  }
  return auth.isAuthenticated ? <SignedIn /> : <Message>A iniciar sessão…</Message>
}

function SignedIn() {
  const auth = useAuth()
  const api = useApi()
  const hash = useHash()
  const [selected, setSelected] = useState<string>()
  const purpose = useState('')
  const link = followedInvitation()
  const followed = link?.id
  const me = useQuery({ queryKey: ['me', followed], queryFn: () => api<Me>(followed ? `/me?invitation=${followed}` : '/me') })

  if (me.isPending) return <Message>A carregar…</Message>
  if (me.isError) return <Message><ErrorMessage error={me.error} /></Message>

  const { organizations, supported, platformAdministrator, invitations } = me.data
  const invalid = followed && ![...organizations.map(({ id }) => id), ...invitations.map(({ organizationId }) => organizationId)].includes(followed)
  const organization = [...organizations, ...supported].find(({ id }) => id === selected) ?? organizations[0] ?? null
  const suspended = organization?.status === 'SUSPENDED'
  const available = pages.filter(({ permission }) => !suspended && organization?.permissions.includes(permission))
  const platform: Entry = { path: '#/platform', label: 'Plataforma', permission: '', page: <PlatformPage /> }
  if (platformAdministrator) available.push(platform)
  const current = available.find(({ path }) => path === hash.split('?')[0]) ?? available[0]

  return (
    <OrganizationContext value={organization}>
      <div className="min-h-dvh bg-slate-50 text-slate-900">
        <header className="flex flex-wrap items-center gap-x-6 gap-y-2 border-b border-slate-300 bg-white px-4 py-3">
          <strong>UTP</strong>
          <nav aria-label="Principal" className="flex flex-1 flex-wrap gap-x-4 gap-y-1 text-sm">
            {available.map(({ path, label }) => (
              <a
                key={path}
                href={path}
                aria-current={path === current?.path ? 'page' : undefined}
                className="rounded px-1 py-1 hover:underline aria-[current=page]:font-semibold aria-[current=page]:text-blue-700"
              >
                {label}
              </a>
            ))}
          </nav>
          {(organizations.length > 1 || supported.length > 0) && (
            <Select label="Organização" value={organization?.id ?? ''} onChange={(event) => setSelected(event.target.value)}>
              {organizations.length === 0 && <option value="">Nenhuma</option>}
              {organizations.map(({ id, name }) => (
                <option key={id} value={id}>
                  {name}
                </option>
              ))}
              {supported.map(({ id, name }) => (
                <option key={id} value={id}>
                  {name} (apoio)
                </option>
              ))}
            </Select>
          )}
          <span className="text-sm">{organizations.length === 1 ? `${me.data.name}, ${organization?.name}` : me.data.name}</span>
          <Button secondary onClick={() => void auth.signoutRedirect()}>
            Sair
          </Button>
        </header>
        {/* The key discards every page's state when the organization changes. */}
        <main key={organization?.id} className="mx-auto max-w-6xl space-y-4 p-4">
          {invitations.map((invitation) => (
            <InvitationCard key={invitation.organizationId} invitation={invitation} linkKey={invitation.organizationId === followed ? link?.key : null} />
          ))}
          {invalid && <p role="alert">Este convite já não é válido, ou foi enviado para outro email. Peça um novo a quem o convidou.</p>}
          {organization?.role === null && (
            <p role="status" className="rounded border border-amber-600 bg-amber-50 p-4">
              Está a ver {organization.name} com acesso de apoio. Só pode consultar, e tudo o que abrir fica na auditoria da organização.
            </p>
          )}
          {suspended && (
            <p role="alert" className="rounded border border-amber-600 bg-amber-50 p-4">
              O acesso a {organization.name} está suspenso por falta de pagamento. Contacte o UTP para o recuperar. As posições continuam a ser
              registadas durante os primeiros 30 dias de suspensão.
            </p>
          )}
          <PurposeContext value={purpose}>
            {current?.page ?? (!suspended && !invalid && invitations.length === 0 && <p>Não pertence a nenhuma organização. Contacte o administrador.</p>)}
          </PurposeContext>
        </main>
      </div>
    </OrganizationContext>
  )
}

function InvitationCard({ invitation, linkKey }: { invitation: Invitation; linkKey?: string | null }) {
  const auth = useAuth()
  const api = useApi()
  const queries = useQueryClient()
  const path = `/invitations/${invitation.organizationId}`
  const accept = useMutation({
    mutationFn: (key?: string) => api(path, { method: 'POST', body: key === undefined ? undefined : { key } }),
    // Signing in again gives a token that names the organization, and asks for the second factor if one is needed.
    onSuccess: () => auth.signinRedirect(),
  })
  const refuse = useMutation({
    mutationFn: () => api(path, { method: 'DELETE' }),
    onSuccess: () => {
      history.replaceState(null, '', '/')
      return queries.invalidateQueries({ queryKey: ['me'] })
    },
  })
  // Whoever set a password from this invitation has answered it already, which the server decides by the key. If it
  // refuses, they are asked. Accepting twice changes nothing.
  const { mutate } = accept
  useEffect(() => {
    if (linkKey) mutate(linkKey)
  }, [linkKey, mutate])

  if (linkKey && accept.isIdle) return null
  if (accept.variables && !accept.isError) return <p role="status">A entrar em {invitation.organizationName}…</p>
  return (
    <Card title={`Convite de ${invitation.organizationName}`}>
      <p className="mb-3 text-sm break-words">
        Se aceitar, passa a ser membro com a função {roles[invitation.role]}, e os administradores desta organização veem o seu nome e email.
      </p>
      <div className="flex flex-wrap gap-2">
        <Button disabled={accept.isPending || accept.isSuccess || refuse.isPending} onClick={() => accept.mutate(undefined)}>
          Aceitar
        </Button>
        <Button secondary disabled={accept.isPending || accept.isSuccess || refuse.isPending} onClick={() => refuse.mutate()}>
          Recusar
        </Button>
      </div>
      <ErrorMessage error={(accept.variables ? null : accept.error) ?? refuse.error} />
    </Card>
  )
}

function Message({ children }: { children: ReactNode }) {
  return <main className="mx-auto max-w-md space-y-4 p-6">{children}</main>
}
