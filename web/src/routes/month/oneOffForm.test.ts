import { describe, expect, it } from 'vitest'
import { makeLine } from '@/test/fakeMonthsApi'
import { emptyOneOffForm, lineToOneOffForm, validateOneOffForm, type OneOffFormValues } from './oneOffForm'

const valid: OneOffFormValues = { ...emptyOneOffForm, name: 'Gift', amount: '25' }

function errorsFor(values: Partial<OneOffFormValues>, ym = '2027-04') {
  const result = validateOneOffForm({ ...valid, ...values }, ym, 'first')
  return result.ok ? {} : result.errors
}

describe('oneOffForm', () => {
  it('starts empty, counting toward leftover', () => {
    expect(emptyOneOffForm).toEqual({ name: '', amount: '', dueDay: '', payLink: '', countsTowardLeftover: true })
  })

  it('a valid form gives the request body for the fixed half; empty optionals are null', () => {
    expect(validateOneOffForm({ ...valid, name: '  Gift ' }, '2027-04', 'second')).toEqual({
      ok: true,
      input: { half: 'second', name: 'Gift', amountCents: 2500, dueDay: null, payLink: null, countsTowardLeftover: true },
    })
    expect(
      validateOneOffForm(
        { name: 'Repair', amount: '1,234.5', dueDay: ' 30 ', payLink: ' https://fix.example.com ', countsTowardLeftover: false },
        '2027-04',
        'first',
      ),
    ).toEqual({
      ok: true,
      input: {
        half: 'first', name: 'Repair', amountCents: 123450, dueDay: 30,
        payLink: 'https://fix.example.com', countsTowardLeftover: false,
      },
    })
  })

  it('requires a name', () => {
    expect(errorsFor({ name: '' }).name).toBe('Enter a name.')
    expect(errorsFor({ name: '   ' }).name).toBe('Enter a name.')
  })

  it('requires dollars of 0 or more with at most 2 decimals', () => {
    expect(errorsFor({ amount: '' }).amount).toBe('Enter an amount.')
    for (const bad of ['-1', '1.234', 'abc', '1,23']) {
      expect(errorsFor({ amount: bad }).amount).toBe('Enter a dollar amount of 0 or more, with at most 2 decimal places.')
    }
    expect(errorsFor({ amount: '0' })).toEqual({})
    expect(errorsFor({ amount: '$19.99' })).toEqual({})
  })

  it('a due day, if given, is 1 to the month’s last day', () => {
    expect(errorsFor({ dueDay: '' })).toEqual({})
    expect(errorsFor({ dueDay: '30' })).toEqual({})
    for (const bad of ['0', '31', 'x', '1.5', '-2']) {
      expect(errorsFor({ dueDay: bad }).dueDay).toBe('Enter a day from 1 to 30, or leave it empty.')
    }
    expect(errorsFor({ dueDay: '29' }, '2027-02').dueDay).toBe('Enter a day from 1 to 28, or leave it empty.')
    expect(errorsFor({ dueDay: '29' }, '2028-02')).toEqual({})
    expect(errorsFor({ dueDay: '31' }, '2027-05')).toEqual({})
  })

  it('a pay link, if given, is http(s)', () => {
    expect(errorsFor({ payLink: '   ' })).toEqual({})
    for (const bad of ['example.com', 'ftp://x.example.com', 'https://', 'javascript:alert(1)']) {
      expect(errorsFor({ payLink: bad }).payLink).toBe('Enter a full web address starting with http:// or https://.')
    }
  })

  it('reports every bad field at once', () => {
    expect(Object.keys(errorsFor({ name: '', amount: 'x', dueDay: '99', payLink: 'nope' })).sort()).toEqual([
      'amount', 'dueDay', 'name', 'payLink',
    ])
  })

  it('turns a line into form values for editing', () => {
    const line = makeLine({ id: 9, billId: null, name: 'Gift', amountCents: 2550, dueDay: 15, payLink: null, countsTowardLeftover: false })
    expect(lineToOneOffForm(line)).toEqual({ name: 'Gift', amount: '25.50', dueDay: '15', payLink: '', countsTowardLeftover: false })
    expect(lineToOneOffForm({ ...line, payLink: 'https://x.example.com' }).payLink).toBe('https://x.example.com')
  })
})
