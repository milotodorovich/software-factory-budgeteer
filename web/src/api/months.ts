import type { Half } from './bills'
import { ApiError, apiGet, apiSend } from './client'

export type BillStatus = 'due' | 'submitted' | 'paid'

/**
 * A line's installment figures, computed by the API: what this payment takes
 * off the loan's remaining balance, the balance left after it, and whether the
 * payment is capped at the balance (paymentCents < amountCents).
 */
export type LineInstallment = {
  paymentCents: number
  balanceAfterCents: number
  capped: boolean
}

/** A budget month's own copy of a bill. Amounts are integer cents. */
export type Line = {
  id: number
  /** The source bill; null for a one-off line (added to this month only, never copied). */
  billId: number | null
  name: string
  amountCents: number
  dueDay: number
  half: Half
  payLink: string | null
  countsTowardLeftover: boolean
  status: BillStatus
  /** Set only when the source bill is an installment bill; null otherwise. */
  installment: LineInstallment | null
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

/**
 * A one-off line for one half of one month: no source bill, never copied into
 * another month. A null dueDay makes the API use the half's first day (1 or 15).
 */
export type OneOffInput = {
  half: Half
  name: string
  amountCents: number
  dueDay: number | null
  payLink: string | null
  countsTowardLeftover: boolean
}

/** A one-off's editable fields; its half changes only through moveLine. */
export type OneOffUpdate = Omit<OneOffInput, 'half'>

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

/** Adds a one-off line to a half of budget month `ym`; answers the new line (201). */
export function createOneOff(ym: string, input: OneOffInput): Promise<Line> {
  return apiSend<Line>('POST', `/months/${ym}/lines`, input)
}

/** Replaces a one-off line's editable fields. A copied line answers 409. */
export function updateOneOff(ym: string, id: number, input: OneOffUpdate): Promise<Line> {
  return apiSend<Line>('PUT', `/months/${ym}/lines/${id}`, input)
}

/** Removes a one-off line (204). A copied line answers 409. */
export async function deleteOneOff(ym: string, id: number): Promise<void> {
  await apiSend<undefined>('DELETE', `/months/${ym}/lines/${id}`)
}

/** Moves a line to `half` for this month only; the recurring bill's half is unchanged. */
export function moveLine(ym: string, id: number, half: Half): Promise<Line> {
  return apiSend<Line>('PUT', `/months/${ym}/lines/${id}/half`, { half })
}
