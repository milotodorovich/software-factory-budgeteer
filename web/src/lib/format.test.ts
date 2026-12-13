import { describe, expect, it } from 'vitest'
import { centsToDollarInput, formatCents, formatDate, formatDue, ordinal, parseDollarsToCents } from './format'

describe('formatCents', () => {
  it.each([
    [123456, '$1,234.56'],
    [0, '$0.00'],
    [5, '$0.05'],
    [10, '$0.10'],
    [100, '$1.00'],
    [1999, '$19.99'],
    [100000000, '$1,000,000.00'],
    [-250, '-$2.50'],
  ])('%i cents -> %s', (cents, text) => {
    expect(formatCents(cents)).toBe(text)
  })

  it('centsToDollarInput drops the symbol and grouping', () => {
    expect(centsToDollarInput(123456)).toBe('1234.56')
    expect(centsToDollarInput(0)).toBe('0.00')
  })
})

describe('ordinal', () => {
  const expected: Record<number, string> = {
    1: '1st', 2: '2nd', 3: '3rd', 4: '4th', 5: '5th', 6: '6th', 7: '7th', 8: '8th', 9: '9th',
    10: '10th', 11: '11th', 12: '12th', 13: '13th', 14: '14th', 15: '15th', 16: '16th',
    17: '17th', 18: '18th', 19: '19th', 20: '20th', 21: '21st', 22: '22nd', 23: '23rd',
    24: '24th', 25: '25th', 26: '26th', 27: '27th', 28: '28th', 29: '29th', 30: '30th', 31: '31st',
  }
  it('covers every day 1-31, including 11th-13th and 21st-23rd', () => {
    for (let day = 1; day <= 31; day++) {
      expect(ordinal(day), String(day)).toBe(expected[day])
    }
  })
})

describe('formatDue', () => {
  it('monthly bills show an ordinal', () => {
    expect(formatDue({ kind: 'monthly', dueDay: 28, dueMonth: null })).toBe('28th')
    expect(formatDue({ kind: 'monthly', dueDay: 1, dueMonth: null })).toBe('1st')
  })
  it('annual bills show "Mon D"', () => {
    expect(formatDue({ kind: 'annual', dueDay: 15, dueMonth: 3 })).toBe('Mar 15')
    expect(formatDue({ kind: 'annual', dueDay: 1, dueMonth: 1 })).toBe('Jan 1')
    expect(formatDue({ kind: 'annual', dueDay: 31, dueMonth: 12 })).toBe('Dec 31')
    expect(formatDue({ kind: 'annual', dueDay: 29, dueMonth: 2 })).toBe('Feb 29')
  })
})

describe('parseDollarsToCents', () => {
  it.each([
    ['19.99', 1999],
    ['0.1', 10],
    ['0.10', 10],
    ['0', 0],
    ['0.00', 0],
    ['5', 500],
    ['5.5', 550],
    ['1,234.56', 123456],
    ['1234.56', 123456],
    ['12,345,678', 1234567800],
    ['$42.07', 4207],
    ['  7.25  ', 725],
    ['0.29', 29],
    ['1.15', 115],
    ['4.35', 435],
  ])('%j -> %i cents, exactly', (text, cents) => {
    expect(parseDollarsToCents(text)).toBe(cents)
  })

  // 0012: every unambiguous way to type zero is $0.00 (0 cents), not an error.
  it.each(['0', '0.0', '0.00', '00.00', '$0', '$0.00', '.0', '.00', '$.00', '0.', '$0.', '  0.00  '])(
    'zero spelling %j -> 0 cents',
    (text) => {
      expect(parseDollarsToCents(text)).toBe(0)
    },
  )

  it.each([
    '-1', '-0.5', '-0', '-0.00', '1.234', '0.000', '.000', '.', '$.', 'abc', '', '   ', '1,23', '12,34.5',
    '0,00', '1.', '.5', '1e3', '0x10', '1 000', '$', 'NaN',
  ])(
    'rejects %j',
    (text) => {
      expect(parseDollarsToCents(text)).toBeNull()
    },
  )
})

describe('formatDate', () => {
  it.each([
    ['2027-03-10', 'Mar 10, 2027'],
    ['2026-12-01', 'Dec 1, 2026'],
    ['2028-02-29', 'Feb 29, 2028'],
    ['2027-01-31', 'Jan 31, 2027'],
  ])('%s -> %s', (iso, text) => {
    expect(formatDate(iso)).toBe(text)
  })

  it('returns anything that is not YYYY-MM-DD as given', () => {
    expect(formatDate('2027-13-01')).toBe('2027-13-01')
    expect(formatDate('soon')).toBe('soon')
  })
})
