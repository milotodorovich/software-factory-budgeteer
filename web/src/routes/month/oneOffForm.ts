import type { Half } from '@/api/bills'
import type { Line, OneOffInput } from '@/api/months'
import { centsToDollarInput, parseDollarsToCents } from '@/lib/format'
import { lastDay } from '@/lib/month'
import { isHttpUrl, parseDueDay } from '../bills/billForm'

/**
 * What the one-off dialog holds while the owner types: raw strings, parsed on
 * submit. The half is not a field: it is fixed to the section the dialog was
 * opened from (or the line's current half when editing).
 */
export type OneOffFormValues = {
  name: string
  amount: string
  /** "" means no due day: the API then uses the half's first day. */
  dueDay: string
  payLink: string
  countsTowardLeftover: boolean
}

export type OneOffFormField = keyof OneOffFormValues
export type OneOffFormErrors = Partial<Record<OneOffFormField, string>>

export const emptyOneOffForm: OneOffFormValues = {
  name: '',
  amount: '',
  dueDay: '',
  payLink: '',
  countsTowardLeftover: true,
}

/** A one-off line as form values, for editing. */
export function lineToOneOffForm(line: Line): OneOffFormValues {
  return {
    name: line.name,
    amount: centsToDollarInput(line.amountCents),
    dueDay: String(line.dueDay),
    payLink: line.payLink ?? '',
    countsTowardLeftover: line.countsTowardLeftover,
  }
}

/**
 * Checks the form the way the API will for budget month `ym`, so mistakes show
 * next to their field before anything is sent. Returns the errors, or the
 * request body for `half` when valid.
 */
export function validateOneOffForm(
  values: OneOffFormValues,
  ym: string,
  half: Half,
): { ok: true; input: OneOffInput } | { ok: false; errors: OneOffFormErrors } {
  const errors: OneOffFormErrors = {}

  const name = values.name.trim()
  if (name === '') errors.name = 'Enter a name.'

  const amountCents = parseDollarsToCents(values.amount)
  if (amountCents === null) {
    errors.amount =
      values.amount.trim() === ''
        ? 'Enter an amount.'
        : 'Enter a dollar amount of 0 or more, with at most 2 decimal places.'
  }

  const days = lastDay(ym)
  let dueDay: number | null = null
  if (values.dueDay.trim() !== '') {
    dueDay = parseDueDay(values.dueDay)
    if (dueDay === null || dueDay > days) {
      errors.dueDay = `Enter a day from 1 to ${days}, or leave it empty.`
    }
  }

  const payLink = values.payLink.trim()
  if (payLink !== '' && !isHttpUrl(payLink)) {
    errors.payLink = 'Enter a full web address starting with http:// or https://.'
  }

  if (Object.keys(errors).length > 0) return { ok: false, errors }

  return {
    ok: true,
    input: {
      half,
      name,
      amountCents: amountCents!,
      dueDay,
      payLink: payLink === '' ? null : payLink,
      countsTowardLeftover: values.countsTowardLeftover,
    },
  }
}
