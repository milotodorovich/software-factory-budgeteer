import type { Bill, BillInput, BillKind, Half } from '@/api/bills'
import { MONTH_NAMES, centsToDollarInput, parseDollarsToCents } from '@/lib/format'

/** What the add/edit dialog holds while the owner types: raw strings, parsed on submit. */
export type BillFormValues = {
  name: string
  amount: string
  kind: BillKind
  /** "" (not chosen) or "1".."12". */
  dueMonth: string
  dueDay: string
  half: Half
  payLink: string
  countsTowardLeftover: boolean
  /** Installment only: dollars as typed, parsed to cents like the amount. */
  remainingBalance: string
  /** Installment only: "" or YYYY-MM-DD (a date input's value). */
  endDate: string
}

export type BillFormField = keyof BillFormValues
export type BillFormErrors = Partial<Record<BillFormField, string>>

export const emptyBillForm: BillFormValues = {
  name: '',
  amount: '',
  kind: 'monthly',
  dueMonth: '',
  dueDay: '',
  half: 'first',
  payLink: '',
  countsTowardLeftover: true,
  remainingBalance: '',
  endDate: '',
}

export function billToForm(bill: Bill): BillFormValues {
  return {
    name: bill.name,
    amount: centsToDollarInput(bill.amountCents),
    kind: bill.kind,
    dueMonth: bill.dueMonth === null ? '' : String(bill.dueMonth),
    dueDay: String(bill.dueDay),
    half: bill.half,
    payLink: bill.payLink ?? '',
    countsTowardLeftover: bill.countsTowardLeftover,
    remainingBalance: bill.remainingBalanceCents === null ? '' : centsToDollarInput(bill.remainingBalanceCents),
    endDate: bill.endDate ?? '',
  }
}

/** The day as an integer 1-31, or null. */
export function parseDueDay(text: string): number | null {
  if (!/^\d{1,2}$/.test(text.trim())) return null
  const day = Number(text.trim())
  return day >= 1 && day <= 31 ? day : null
}

/** 1-14 -> first half, 15-31 -> second half (the API's default too). */
export function defaultHalf(dueDay: number): Half {
  return dueDay <= 14 ? 'first' : 'second'
}

/** The longest each month can be; Feb 29 is allowed for an annual bill. */
const MAX_DAY_IN_MONTH = [31, 29, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31]

/**
 * True for a real calendar date written YYYY-MM-DD ("2027-02-30" is not), the
 * same rule as the API's. Checked on the numbers, so no time zone is involved.
 */
export function isIsoDate(text: string): boolean {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(text)
  if (!match) return false
  const [year, month, day] = [Number(match[1]), Number(match[2]), Number(match[3])]
  if (month < 1 || month > 12 || day < 1) return false
  const leap = (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0
  const days = month === 2 ? (leap ? 29 : 28) : MAX_DAY_IN_MONTH[month - 1]
  return day <= days
}

export function isHttpUrl(text: string): boolean {
  if (/[\s\x00-\x1f\x7f]/.test(text)) return false
  try {
    const url = new URL(text)
    return (url.protocol === 'http:' || url.protocol === 'https:') && url.hostname !== ''
  } catch {
    return false
  }
}

/**
 * Checks the form the way the API will, so mistakes show next to their field
 * before anything is sent. Returns the errors, or the request body when valid.
 */
export function validateBillForm(
  values: BillFormValues,
): { ok: true; input: BillInput } | { ok: false; errors: BillFormErrors } {
  const errors: BillFormErrors = {}

  const name = values.name.trim()
  if (name === '') errors.name = 'Enter a name.'

  const amountCents = parseDollarsToCents(values.amount)
  if (amountCents === null) {
    errors.amount =
      values.amount.trim() === ''
        ? 'Enter an amount.'
        : 'Enter a dollar amount of 0 or more, with at most 2 decimal places.'
  }

  let dueMonth: number | null = null
  if (values.kind === 'annual') {
    dueMonth = values.dueMonth === '' ? null : Number(values.dueMonth)
    if (dueMonth === null) errors.dueMonth = 'Choose the month it is due.'
  }

  const dueDay = parseDueDay(values.dueDay)
  if (values.dueDay.trim() === '') {
    errors.dueDay = 'Enter the day it is due.'
  } else if (dueDay === null) {
    errors.dueDay = 'Enter a day from 1 to 31.'
  } else if (dueMonth !== null && dueDay > MAX_DAY_IN_MONTH[dueMonth - 1]) {
    errors.dueDay = `${MONTH_NAMES[dueMonth - 1]} has no day ${dueDay}.`
  }

  const payLink = values.payLink.trim()
  if (payLink !== '' && !isHttpUrl(payLink)) {
    errors.payLink = 'Enter a full web address starting with http:// or https://.'
  }

  let remainingBalanceCents: number | null = null
  let endDate: string | null = null
  if (values.kind === 'installment') {
    remainingBalanceCents = parseDollarsToCents(values.remainingBalance)
    if (remainingBalanceCents === null) {
      errors.remainingBalance =
        values.remainingBalance.trim() === ''
          ? 'Enter the remaining balance.'
          : 'Enter a dollar amount of 0 or more, with at most 2 decimal places.'
    }
    endDate = values.endDate.trim()
    if (endDate === '') errors.endDate = 'Enter the end date.'
    else if (!isIsoDate(endDate)) errors.endDate = 'Enter a real date.'
  }

  if (Object.keys(errors).length > 0) return { ok: false, errors }

  return {
    ok: true,
    input: {
      name,
      amountCents: amountCents!,
      kind: values.kind,
      dueDay: dueDay!,
      dueMonth,
      half: values.half,
      payLink: payLink === '' ? null : payLink,
      countsTowardLeftover: values.countsTowardLeftover,
      remainingBalanceCents,
      endDate,
    },
  }
}
