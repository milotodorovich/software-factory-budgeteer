import type { Half } from './bills'
import { ApiError, apiGet, apiSend } from './client'

export type BillStatus = 'due' | 'submitted' | 'paid'

/** A budget month's own copy of a bill. Amounts are integer cents. */
export type Line = {
  id: number
  /** The source bill; null only for one-off lines (a later feature). */
  billId: number | null
  name: string
  amountCents: number
  dueDay: number
  half: Half
  payLink: string | null
  countsTowardLeftover: boolean
  status: BillStatus
}

export type IncomeEntry = {
  id: number
  half: Half
  amountCents: number
  label: string | null
}

/** Totals in integer cents, computed by the API. leftoverCents may be negative. */
export type Totals = {
  billsCents: number
  countedCents: number
  incomeCents: number
  leftoverCents: number
}

export type HalfBody = {
  lines: Line[]
  income: IncomeEntry[]
  totals: Totals
}

/** Body of GET /api/months/:ym (and of a 201 from POST /api/months). */
export type BudgetMonth = {
  month: string
  halves: { first: HalfBody; second: HalfBody }
  totals: Totals
}

export type IncomeInput = { half: Half; amountCents: number; label: string | null }
export type IncomeUpdate = { amountCents: number; label: string | null }

/**
 * A pay-run change to one line: its bill status, its amount for this month only
 * (the recurring bill's default amount never changes), or both.
 */
export type LinePatch =
  | { status: BillStatus; amountCents?: number }
  | { status?: BillStatus; amountCents: number }

/** Every stored budget month (YYYY-MM), newest first. */
export async function listMonths(): Promise<string[]> {
  const { months } = await apiGet<{ months: string[] }>('/months')
  return months
}

/** The budget month `ym`, or null when it has not been created yet (a 404). */
export async function getMonth(ym: string): Promise<BudgetMonth | null> {
  try {
    return await apiGet<BudgetMonth>(`/months/${ym}`)
  } catch (error) {
    if (error instanceof ApiError && error.status === 404) return null
    throw error
  }
}

/** Creates budget month `ym` from the active bills. A 409 means it already exists. */
export function createMonth(ym: string): Promise<BudgetMonth> {
  return apiSend<BudgetMonth>('POST', '/months', { month: ym })
}

export function createIncome(ym: string, input: IncomeInput): Promise<IncomeEntry> {
  return apiSend<IncomeEntry>('POST', `/months/${ym}/income`, input)
}

export function updateIncome(ym: string, id: number, input: IncomeUpdate): Promise<IncomeEntry> {
  return apiSend<IncomeEntry>('PUT', `/months/${ym}/income/${id}`, input)
}

/** Removes an income entry. The API answers 204 with no body. */
export async function deleteIncome(ym: string, id: number): Promise<void> {
  await apiSend<undefined>('DELETE', `/months/${ym}/income/${id}`)
}

/** Sets a line's status and/or this month's amount; answers the updated line. */
export function updateLine(ym: string, id: number, patch: LinePatch): Promise<Line> {
  return apiSend<Line>('PATCH', `/months/${ym}/lines/${id}`, patch)
}
