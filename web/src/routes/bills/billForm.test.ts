import { describe, expect, it } from 'vitest'
import { makeBill } from '@/test/fakeBillsApi'
import { billToForm, emptyBillForm, isIsoDate, validateBillForm, type BillFormValues } from './billForm'

const loan: BillFormValues = {
  ...emptyBillForm,
  name: 'Car loan',
  amount: '120',
  kind: 'installment',
  dueDay: '10',
  remainingBalance: '4,200.50',
  endDate: '2027-03-10',
}

describe('billForm installment fields', () => {
  it('parses the balance to cents and keeps the end date', () => {
    const result = validateBillForm(loan)
    expect(result).toEqual({
      ok: true,
      input: {
        name: 'Car loan',
        amountCents: 12000,
        kind: 'installment',
        dueDay: 10,
        dueMonth: null,
        half: 'first',
        payLink: null,
        countsTowardLeftover: true,
        remainingBalanceCents: 420050,
        endDate: '2027-03-10',
      },
    })
  })

  it('accepts a balance of 0', () => {
    const result = validateBillForm({ ...loan, remainingBalance: '0' })
    expect(result.ok && result.input.remainingBalanceCents).toBe(0)
  })

  it('requires the balance and the end date', () => {
    expect(validateBillForm({ ...loan, remainingBalance: ' ', endDate: '' })).toEqual({
      ok: false,
      errors: { remainingBalance: 'Enter the remaining balance.', endDate: 'Enter the end date.' },
    })
  })

  it.each(['-1', '1.234', 'abc', '$'])('rejects the balance %j', (balance) => {
    const result = validateBillForm({ ...loan, remainingBalance: balance })
    expect(result).toEqual({
      ok: false,
      errors: { remainingBalance: 'Enter a dollar amount of 0 or more, with at most 2 decimal places.' },
    })
  })

  it.each(['2027-02-30', '2027-04-31', '2027-13-01', '2027-3-10', 'soon'])('rejects the end date %j', (date) => {
    expect(validateBillForm({ ...loan, endDate: date })).toEqual({
      ok: false,
      errors: { endDate: 'Enter a real date.' },
    })
  })

  it('ignores the installment fields (sends null) for monthly and annual bills', () => {
    for (const kind of ['monthly', 'annual'] as const) {
      const result = validateBillForm({ ...loan, kind, dueMonth: '3', remainingBalance: 'junk', endDate: 'junk' })
      expect(result.ok).toBe(true)
      if (result.ok) {
        expect(result.input.remainingBalanceCents).toBeNull()
        expect(result.input.endDate).toBeNull()
      }
    }
  })

  it('sends no due month for an installment bill', () => {
    const result = validateBillForm({ ...loan, dueMonth: '3' })
    expect(result.ok && result.input.dueMonth).toBeNull()
  })

  it('billToForm prefills both fields, and leaves them empty for other bills', () => {
    const form = billToForm(
      makeBill({ id: 1, kind: 'installment', remainingBalanceCents: 420000, endDate: '2027-03-10' }),
    )
    expect(form.remainingBalance).toBe('4200.00')
    expect(form.endDate).toBe('2027-03-10')
    const monthly = billToForm(makeBill({ id: 2 }))
    expect(monthly.remainingBalance).toBe('')
    expect(monthly.endDate).toBe('')
  })
})

describe('isIsoDate', () => {
  it.each(['2027-03-10', '2028-02-29', '2000-02-29', '2026-12-31'])('accepts %s', (d) => {
    expect(isIsoDate(d)).toBe(true)
  })
  it.each(['2027-02-29', '1900-02-29', '2027-02-30', '2027-00-01', '2027-01-00', '2027-1-01', ''])('rejects %j', (d) => {
    expect(isIsoDate(d)).toBe(false)
  })
})
