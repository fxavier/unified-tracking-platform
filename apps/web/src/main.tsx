import { QueryCache, QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { InMemoryWebStorage, WebStorageStateStore } from 'oidc-client-ts'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { AuthProvider } from 'react-oidc-context'
import { App } from './App'
import { ApiError } from './api'
import './index.css'

const queryClient = new QueryClient({
  queryCache: new QueryCache({
    // What the person may do has changed, for example because the organization was suspended.
    onError: (error) => {
      if (error instanceof ApiError && error.status === 403) void queryClient.invalidateQueries({ queryKey: ['me'] })
    },
  }),
  defaultOptions: { queries: { retry: (count, error) => !(error instanceof ApiError && error.status < 500) && count < 2 } },
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AuthProvider
      authority={`${import.meta.env.DEV ? 'http://localhost:8080' : location.origin}/auth/realms/utp`}
      client_id="utp-web"
      redirect_uri={`${location.origin}/`}
      post_logout_redirect_uri={`${location.origin}/`}
      // Keycloak includes a person's organizations only when this scope is requested.
      scope="openid profile email organization:*"
      // Tokens stay in memory only (specification §8.1). After a reload, Keycloak's own session signs the person in again.
      userStore={new WebStorageStateStore({ store: new InMemoryWebStorage() })}
      onSigninCallback={(user) => history.replaceState(null, '', `/${user?.url_state ?? ''}`)}
    >
      <QueryClientProvider client={queryClient}>
        <App />
      </QueryClientProvider>
    </AuthProvider>
  </StrictMode>,
)
