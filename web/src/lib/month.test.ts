import { describe, expect, it } from 'vitest'
import { currentYm, isYm, nextYm, prevYm, shiftYm, ymLabel } from './month'

describe('month helpers', () => {
  it('isYm accepts YYYY-MM with month 01-12 only', () => {
    for (const ok of ['2026-01', '2026-12', '1999-09']) expect(isYm(ok)).toBe(true)
    for (const bad of ['2026-13', '2026-00', '2026-1', '26-01', '2026-01-01', '', 'abc']) expect(isYm(bad)).toBe(false)
  })

  it('currentYm uses the local date', () => {
    expect(currentYm(new Date(2026, 11, 31, 23, 59))).toBe('2026-12')
    expect(currentYm(new Date(2027, 0, 1, 0, 0))).toBe('2027-01')
  })

  it('next and previous wrap across the year boundary', () => {
    expect(nextYm('2026-12')).toBe('2027-01')
    expect(nextYm('2026-11')).toBe('2026-12')
    expect(prevYm('2026-01')).toBe('2025-12')
    expect(prevYm('2026-12')).toBe('2026-11')
    expect(shiftYm('2026-06', 18)).toBe('2027-12')
    expect(shiftYm('2026-06', -18)).toBe('2024-12')
  })

  it('ymLabel names the month', () => {
    expect(ymLabel('2026-12')).toBe('December 2026')
    expect(ymLabel('2027-01')).toBe('January 2027')
  })
})
