/**
 * Budget month (YYYY-MM) helpers for the web app: validation, the current month
 * and the current pay run's half from the browser's local date, neighbouring
 * months, the display label, and a half's pay-run progress. Integer arithmetic
 * only, and no money math (totals and leftover come from the API).
 */
import type { Half } from '@/api/bills'
import type { BillStatus } from '@/api/months'
import { MONTH_NAMES } from './format'

const YM = /^(\d{4})-(0[1-9]|1[0-2])$/

/** True for YYYY-MM with month 01-12: "2026-12" yes; "2026-13", "2026-1", "26-01" no. */
export function isYm(value: string): boolean {
  return YM.test(value)
}

function toYm(year: number, month: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}`
}

/** The month of `date` in the browser's local time zone. */
export function currentYm(date: Date = new Date()): string {
  return toYm(date.getFullYear(), date.getMonth() + 1)
}

/** `ym` moved by `delta` calendar months: shiftYm("2026-12", 1) -> "2027-01". */
export function shiftYm(ym: string, delta: number): string {
  const [year, month] = ym.split('-').map(Number)
  const index = year * 12 + (month - 1) + delta
  return toYm(Math.floor(index / 12), (index % 12) + 1)
}

export const nextYm = (ym: string) => shiftYm(ym, 1)
export const prevYm = (ym: string) => shiftYm(ym, -1)

/** The number of days in `ym`: 30 for "2027-04", 28 for "2027-02", 29 for "2028-02". */
export function lastDay(ym: string): number {
  const [year, month] = ym.split('-').map(Number)
  if (month === 2) {
    const leap = (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0
    return leap ? 29 : 28
  }
  return [4, 6, 9, 11].includes(month) ? 30 : 31
}

/** "2026-12" -> "December 2026". */
export function ymLabel(ym: string): string {
  const [year, month] = ym.split('-').map(Number)
  return `${MONTH_NAMES[month - 1]} ${year}`
}

/**
 * The half whose pay run is current on `date` (browser local date): the first
 * half from the 1st to the 15th, the second half from the 16th to the end.
 */
export function currentHalf(date: Date = new Date()): Half {
  return date.getDate() <= 15 ? 'first' : 'second'
}

export type HalfProgress = { paid: number; submitted: number; total: number }

/** How far a half's pay run has got: counts of lines by status (every line counts). */
export function halfProgress(lines: { status: BillStatus }[]): HalfProgress {
  return {
    paid: lines.filter((l) => l.status === 'paid').length,
    submitted: lines.filter((l) => l.status === 'submitted').length,
    total: lines.length,
  }
}

/** "3 of 8 paid, 2 submitted". */
export function progressLabel({ paid, submitted, total }: HalfProgress): string {
  return `${paid} of ${total} paid, ${submitted} submitted`
}

/** The pay-run step after `status`: due -> submitted -> paid; null after paid. */
export function nextStatus(status: BillStatus): BillStatus | null {
  return status === 'due' ? 'submitted' : status === 'submitted' ? 'paid' : null
}

/** The step back from `status`: paid -> submitted -> due; null before due. */
export function prevStatus(status: BillStatus): BillStatus | null {
  return status === 'paid' ? 'submitted' : status === 'submitted' ? 'due' : null
}
