import { createContext, useContext } from 'react'
import { Select } from './ui'

export const purposes: Record<string, string> = {
  OPERATIONS: 'Operação da frota',
  INCIDENT: 'Incidente',
  CUSTOMER_QUERY: 'Pedido de um cliente',
  DRIVER_CONDUCT: 'Conduta do motorista',
  PRIVACY_REQUEST: 'Pedido legal ou de privacidade',
}

/** Chosen once and kept in memory only, so that signing out or closing the page forgets it. */
export const PurposeContext = createContext<[string, (purpose: string) => void]>(['', () => {}])

export function PurposeSelect() {
  const [purpose, setPurpose] = useContext(PurposeContext)
  return (
    <Select label="Finalidade da consulta (fica registada)" required value={purpose} onChange={(event) => setPurpose(event.target.value)}>
      <PurposeOptions />
    </Select>
  )
}

export function PurposeOptions() {
  return (
    <>
      <option value="">Escolha…</option>
      {Object.entries(purposes).map(([value, label]) => (
        <option key={value} value={value}>
          {label}
        </option>
      ))}
    </>
  )
}
