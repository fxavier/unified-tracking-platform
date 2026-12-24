import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode, SelectHTMLAttributes } from 'react'
import { ApiError } from './api'

const field = 'mt-1 w-full rounded border border-slate-400 bg-white px-3 py-2'

export function Button({ secondary, ...props }: { secondary?: boolean } & ButtonHTMLAttributes<HTMLButtonElement>) {
  const look = secondary ? 'border border-slate-400 bg-white hover:bg-slate-100' : 'bg-blue-700 text-white hover:bg-blue-800'
  return <button type="button" {...props} className={`rounded px-3 py-2 text-sm font-medium disabled:opacity-50 ${look}`} />
}

export function Input({ label, ...props }: { label: string } & InputHTMLAttributes<HTMLInputElement>) {
  return (
    <label className="block text-sm">
      {label}
      <input {...props} className={field} />
    </label>
  )
}

export function Select({ label, ...props }: { label: string } & SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <label className="block text-sm">
      {label}
      <select {...props} className={field} />
    </label>
  )
}

export function Checkbox({ label, ...props }: { label: string } & InputHTMLAttributes<HTMLInputElement>) {
  return (
    <label className="flex items-center gap-2 text-sm">
      <input type="checkbox" {...props} className="size-4" />
      {label}
    </label>
  )
}

export function Card({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="rounded border border-slate-300 bg-white p-4">
      <h2 className="mb-3 font-semibold">{title}</h2>
      {children}
    </section>
  )
}

export function Table({ headers, children }: { headers: string[]; children: ReactNode }) {
  return (
    <div className="overflow-x-auto">
      <table className="w-full text-left text-sm [&_td]:border-t [&_td]:border-slate-200 [&_td]:px-2 [&_td]:py-2 [&_th]:px-2 [&_th]:py-1">
        <thead>
          <tr>
            {headers.map((header) => (
              <th key={header} scope="col">
                {header}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </div>
  )
}

const byStatus: Record<number, string> = {
  400: 'Verifique os dados introduzidos.',
  401: 'A sessão terminou. Recarregue a página.',
  403: 'Não tem permissão para esta operação.',
  404: 'Não encontrado.',
  409: 'Entra em conflito com dados existentes.',
}

export function ErrorMessage({ error }: { error: Error | null }) {
  if (!error) return null
  return <Problem>{(error instanceof ApiError && byStatus[error.status]) || 'Ocorreu um erro. Tente novamente.'}</Problem>
}

export function Problem({ children }: { children: ReactNode }) {
  return (
    <p role="alert" className="mt-2 text-sm font-medium text-red-700">
      {children}
    </p>
  )
}

export function formValues(form: HTMLFormElement): Record<string, string> {
  return Object.fromEntries([...new FormData(form)].map(([name, value]) => [name, String(value).trim()]))
}
