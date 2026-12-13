/**
 * Display and input helpers for bills. Money is integer cents everywhere; these
 * functions are the only place cents become text and text becomes cents, and
 * neither direction uses floating-point arithmetic.
 */

export const MONTH_NAMES = [
  'January', 'February', 'March', 'April', 'May', 'June',
  'July', 'August', 'September', 'October', 'November', 'December',
] as const

/** Integer cents as US dollars: 123456 -> "$1,234.56", 0 -> "$0.00". */
export function formatCents(cents: number): string {
  const sign = cents < 0 ? '-' : ''
  const abs = Math.abs(Math.trunc(cents))
  const dollars = Math.floor(abs / 100)
  const rest = abs % 100
  const grouped = String(dollars).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  return `${sign}$${grouped}.${String(rest).padStart(2, '0')}`
}

/** Integer cents as an editable dollar string without symbol or grouping: 1999 -> "19.99". */
export function centsToDollarInput(cents: number): string {
  return formatCents(cents).replace(/[$,]/g, '')
}

/** 1 -> "1st", 2 -> "2nd", 3 -> "3rd", 11 -> "11th", 21 -> "21st", 22 -> "22nd". */
export function ordinal(n: number): string {
  const lastTwo = n % 100
  if (lastTwo >= 11 && lastTwo <= 13) return `${n}th`
  switch (n % 10) {
    case 1:
      return `${n}st`
    case 2:
      return `${n}nd`
    case 3:
      return `${n}rd`
    default:
      return `${n}th`
  }
}

/** A bill's due date: "28th" for a monthly bill, "Mar 15" for an annual one. */
export function formatDue(bill: { kind: string; dueDay: number; dueMonth: number | null }): string {
  if (bill.kind === 'annual' && bill.dueMonth !== null) {
    return `${MONTH_NAMES[bill.dueMonth - 1].slice(0, 3)} ${bill.dueDay}`
  }
  return ordinal(bill.dueDay)
}

/**
 * An ISO date as "Mon D, YYYY": "2027-03-10" -> "Mar 10, 2027". Works on the
 * text, so no time zone can shift the day. Anything else is returned as given.
 */
export function formatDate(iso: string): string {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso)
  if (!match) return iso
  const month = Number(match[2])
  if (month < 1 || month > 12) return iso
  return `${MONTH_NAMES[month - 1].slice(0, 3)} ${Number(match[3])}, ${match[1]}`
}

const DOLLARS = /^\$?(\d{1,3}(?:,\d{3})+|\d+)(?:\.(\d{1,2}))?$/

/**
 * Zero typed without a whole part or without decimals: ".00", ".0", "$.00",
 * "0.", "$0.". Only zero: ".5" and "1." stay errors, since those are more
 * likely a slip than a deliberate amount.
 */
const ZERO = /^\$?(?:0*\.0{1,2}|0+\.)$/

/**
 * Parses a non-negative dollar amount with at most two decimal places into
 * integer cents, working on the digits as text: "19.99" -> 1999, "0.1" -> 10,
 * "1,234.56" -> 123456, "$5" -> 500, and $0.00 however it is typed ("0",
 * "0.00", "$0.00", ".00", "0.") -> 0. Returns null for anything else ("-1",
 * "1.234", "abc", "", "1,23"). An empty field is null, never 0.
 */
export function parseDollarsToCents(input: string): number | null {
  const text = input.trim()
  if (ZERO.test(text)) return 0
  const match = DOLLARS.exec(text)
  if (!match) return null
  const whole = match[1].replace(/,/g, '')
  const fraction = (match[2] ?? '').padEnd(2, '0')
  const cents = Number(whole) * 100 + Number(fraction)
  return Number.isSafeInteger(cents) ? cents : null
}
