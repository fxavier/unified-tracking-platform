import { useAuth } from 'react-oidc-context'
import { createContext, useContext } from 'react'

export type Organization = {
  id: string
  name: string
  timeZone: string
  status: 'ACTIVE' | 'SUSPENDED'
  /** null while looking at someone else's organization with support access */
  role: Role | null
  permissions: string[]
}
export type Role = 'ADMIN' | 'MANAGER' | 'OPERATOR' | 'VIEWER'
/** @property newAccount whether the invitation created the person's account */
export type Invitation = { organizationId: string; organizationName: string; role: Role; newAccount: boolean }
export type Me = {
  name: string
  platformAdministrator: boolean
  organizations: Organization[]
  supported: Organization[]
  invitations: Invitation[]
}
export const roles: Record<Role, string> = {
  ADMIN: 'Administrador',
  MANAGER: 'Gestor',
  OPERATOR: 'Operador',
  VIEWER: 'Leitor',
}
export type Page<T> = { items: T[]; next: string | null }

export class ApiError extends Error {
  constructor(
    readonly status: number,
    message: string,
  ) {
    super(message)
  }
}

export const OrganizationContext = createContext<Organization | null>(null)

/** The selected organization. Only for pages shown inside one. */
export function useOrganization(): Organization {
  const organization = useContext(OrganizationContext)
  if (!organization) throw new Error('No organization is selected')
  return organization
}

export type Api = <T>(path: string, options?: { method?: string; body?: unknown }) => Promise<T>

export function useApi(): Api {
  const token = useAuth().user?.access_token
  const organization = useContext(OrganizationContext)
  return async (path, { method = 'GET', body } = {}) => {
    const response = await fetch(`/api/v1${path}`, {
      method,
      headers: {
        Authorization: `Bearer ${token}`,
        ...(organization && { 'X-Organization-Id': organization.id }),
        ...(body !== undefined && { 'Content-Type': 'application/json' }),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    if (!response.ok) {
      const problem = await response.json().catch(() => null)
      throw new ApiError(response.status, problem?.detail ?? '')
    }
    const text = await response.text()
    return text ? JSON.parse(text) : undefined
  }
}

export function formatTime(instant: string, timeZone: string) {
  return new Intl.DateTimeFormat('pt', { dateStyle: 'short', timeStyle: 'medium', timeZone }).format(new Date(instant))
}

// Date fields hold the organization's own time, whatever the browser's time zone is.
export function toLocalInput(instant: string | number, timeZone: string) {
  return new Date(instant).toLocaleString('sv-SE', { timeZone }).replace(' ', 'T').slice(0, 16)
}

// ponytail: off by an hour for a few hours around a change to or from summer time, which Mozambique does not have.
export function fromLocalInput(local: string, timeZone: string) {
  const asUtc = Date.parse(`${local}Z`)
  const offset = Date.parse(`${toLocalInput(asUtc, timeZone)}Z`) - asUtc
  return new Date(asUtc - offset).toISOString()
}
