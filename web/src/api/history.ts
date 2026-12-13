import { apiGet } from './client'
import type { Totals } from './months'

/** One stored budget month's totals, as GET /api/history returns them (integer cents). */
export type MonthSummary = {
  /** YYYY-MM */
  month: string
  halves: { first: Totals; second: Totals }
  totals: Totals
}

/** Every stored budget month with its totals, newest first. */
export async function listHistory(): Promise<MonthSummary[]> {
  const { months } = await apiGet<{ months: MonthSummary[] }>('/history')
  return months
}
