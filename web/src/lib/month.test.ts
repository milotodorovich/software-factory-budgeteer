import { describe, expect, it } from 'vitest'
import {
  currentHalf,
  currentYm,
  halfProgress,
  isYm,
  lastDay,
  nextStatus,
  nextYm,
  prevStatus,
  prevYm,
  progressLabel,
  shiftYm,
  ymLabel,
} from './month'

describe('month helpers', () => {
  it('lastDay gives the days in a month, leap years included', () => {
    expect(lastDay('2027-04')).toBe(30)
    expect(lastDay('2027-05')).toBe(31)
    expect(lastDay('2027-02')).toBe(28)
    expect(lastDay('2028-02')).toBe(29)
    expect(lastDay('2100-02')).toBe(28)
    expect(lastDay('2026-12')).toBe(31)
  })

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

  it('currentHalf: the first half on days 1-15, the second from the 16th, by local date', () => {
    expect(currentHalf(new Date(2026, 11, 1, 0, 0))).toBe('first')
    expect(currentHalf(new Date(2026, 11, 15, 23, 59))).toBe('first')
    expect(currentHalf(new Date(2026, 11, 16, 0, 0))).toBe('second')
    expect(currentHalf(new Date(2026, 11, 31, 23, 59))).toBe('second')
    expect(currentHalf(new Date(2027, 1, 28, 12, 0))).toBe('second')
  })

  it('halfProgress counts every line by status', () => {
    expect(halfProgress([])).toEqual({ paid: 0, submitted: 0, total: 0 })
    const lines = [{ status: 'paid' }, { status: 'due' }, { status: 'submitted' }, { status: 'paid' }, { status: 'submitted' }] as const
    expect(halfProgress([...lines])).toEqual({ paid: 2, submitted: 2, total: 5 })
    expect(progressLabel(halfProgress([...lines]))).toBe('2 of 5 paid, 2 submitted')
    expect(progressLabel({ paid: 3, submitted: 2, total: 8 })).toBe('3 of 8 paid, 2 submitted')
  })

  it('nextStatus and prevStatus step through due, submitted, paid', () => {
    expect(nextStatus('due')).toBe('submitted')
    expect(nextStatus('submitted')).toBe('paid')
    expect(nextStatus('paid')).toBeNull()
    expect(prevStatus('paid')).toBe('submitted')
    expect(prevStatus('submitted')).toBe('due')
    expect(prevStatus('due')).toBeNull()
  })
})
