/**
 * Budget month (YYYY-MM) helpers for the web app: validation, the current month
 * from the browser's local date, neighbouring months, and the display label.
 * Integer arithmetic only.
 */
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

/** "2026-12" -> "December 2026". */
export function ymLabel(ym: string): string {
  const [year, month] = ym.split('-').map(Number)
  return `${MONTH_NAMES[month - 1]} ${year}`
}
