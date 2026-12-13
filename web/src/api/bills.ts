import { ApiError, apiGet, apiSend } from './client'
import type { BillStatus } from './months'

/** Monthly, annual (one due month a year), or an installment loan (a balance and an end date). */
export type BillKind = 'monthly' | 'annual' | 'installment'
export type Half = 'first' | 'second'

/** A recurring bill, as every /api/bills response returns it. Amounts are integer cents. */
export type Bill = {
  id: number
  name: string
  amountCents: number
  kind: BillKind
  dueDay: number
  /** 1-12 for annual bills, null for monthly ones. */
  dueMonth: number | null
  half: Half
  payLink: string | null
  countsTowardLeftover: boolean
  /** An installment bill's remaining balance in cents; null for monthly and annual bills. */
  remainingBalanceCents: number | null
  /** An installment bill's end date (YYYY-MM-DD); null for monthly and annual bills. */
  endDate: string | null
  active: boolean
}

/** Body of a create or update. On create the API defaults a missing half from dueDay. */
export type BillInput = Omit<Bill, 'id' | 'active'>

export async function listBills(includeArchived = false): Promise<Bill[]> {
  const { bills } = await apiGet<{ bills: Bill[] }>(
    includeArchived ? '/bills?includeArchived=true' : '/bills',
  )
  return bills
}

export function createBill(input: BillInput): Promise<Bill> {
  return apiSend<Bill>('POST', '/bills', input)
}

export function updateBill(id: number, input: BillInput): Promise<Bill> {
  return apiSend<Bill>('PUT', `/bills/${id}`, input)
}

export function archiveBill(id: number): Promise<Bill> {
  return apiSend<Bill>('POST', `/bills/${id}/archive`)
}

export function unarchiveBill(id: number): Promise<Bill> {
  return apiSend<Bill>('POST', `/bills/${id}/unarchive`)
}

/**
 * A bill's line in one budget month it was copied into: the line's own stored
 * values (this month's amount, its half even if moved, its current status).
 */
export type BillHistoryLine = {
  /** YYYY-MM */
  month: string
  lineId: number
  amountCents: number
  half: Half
  dueDay: number
  status: BillStatus
}

/** Body of GET /api/bills/:id/history: the bill and its lines, newest month first. */
export type BillHistory = { bill: Bill; lines: BillHistoryLine[] }

/** Bill `id` and its line in every budget month, or null for an unknown bill (a 404). */
export async function getBillHistory(id: number): Promise<BillHistory | null> {
  try {
    return await apiGet<BillHistory>(`/bills/${id}/history`)
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null
    throw error
  }
}
