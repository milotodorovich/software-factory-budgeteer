import { vi } from 'vitest'
import type { Half } from '@/api/bills'
import type { BudgetMonth, HalfBody, IncomeEntry, Line, Totals } from '@/api/months'
import type { RecordedRequest } from './fakeBillsApi'
import { jsonResponse } from './render'

/** A line with sensible defaults, for test data. */
export function makeLine(overrides: Partial<Line> & { id: number }): Line {
  return {
    billId: overrides.id,
    name: `Bill ${overrides.id}`,
    amountCents: 1000,
    dueDay: 1,
    half: 'first',
    payLink: null,
    countsTowardLeftover: true,
    status: 'due',
    installment: null,
    ...overrides,
  }
}

type StoredMonth = { lines: Line[]; income: IncomeEntry[] }

/**
 * Test-only stand-in for the API's installment rules, so responses look real:
 * `balances` holds each installment bill's remaining balance by bill id, and
 * `applied` what each paid line took off it, by line id.
 */
type Loans = { balances: Record<number, number>; applied: Record<number, { applied: number; after: number }> }

function withInstallment(line: Line, loans: Loans): Line {
  const balance = line.billId === null ? undefined : loans.balances[line.billId]
  if (balance === undefined) return { ...line, installment: null }
  const stored = loans.applied[line.id]
  if (line.status === 'paid' && stored) {
    return {
      ...line,
      installment: { paymentCents: stored.applied, balanceAfterCents: stored.after, capped: stored.applied < line.amountCents },
    }
  }
  const payment = Math.min(line.amountCents, balance)
  return {
    ...line,
    installment: { paymentCents: payment, balanceAfterCents: balance - payment, capped: payment < line.amountCents },
  }
}

// Test-only stand-in for the API's totals, so responses look real.
function totals(lines: Line[], income: IncomeEntry[]): Totals {
  const sum = (xs: number[]) => xs.reduce((a, b) => a + b, 0)
  const counted = sum(lines.filter((l) => l.countsTowardLeftover).map((l) => l.amountCents))
  const incomeCents = sum(income.map((e) => e.amountCents))
  return {
    billsCents: sum(lines.map((l) => l.amountCents)),
    countedCents: counted,
    incomeCents,
    leftoverCents: incomeCents - counted,
  }
}

// Same rule as budgeteer.domain.month/line-sort-key: due day, then amount
// (largest first), then name ignoring case, then id.
function lineOrder(a: Line, b: Line) {
  return (
    a.dueDay - b.dueDay ||
    b.amountCents - a.amountCents ||
    a.name.toLowerCase().localeCompare(b.name.toLowerCase()) ||
    a.id - b.id
  )
}

function body(month: string, stored: StoredMonth, loans: Loans): BudgetMonth {
  const half = (h: Half): HalfBody => {
    const lines = stored.lines
      .filter((l) => l.half === h)
      .map((l) => withInstallment(l, loans))
      .sort(lineOrder)
    const income = stored.income.filter((e) => e.half === h).sort((a, b) => a.id - b.id)
    return { lines, income, totals: totals(lines, income) }
  }
  const first = half('first')
  const second = half('second')
  const t = totals(stored.lines, stored.income)
  return { month, halves: { first, second }, totals: t }
}

/**
 * Replaces fetch with an in-memory /api/months: GET/POST months, GET one month
 * (404 when absent), income create/update/delete, PATCH of a line's status
 * and/or amount (404 for a line that is not in that month), one-off lines
 * (POST /lines; PUT and DELETE /lines/:id, 409 for a copied line) and moving a
 * line (PUT /lines/:id/half). A one-off with no due day gets its half's first
 * day, like the API. Lines are listed in each half by due day, then name. A created month
 * starts with `template` lines and no income. Every request is recorded.
 * `nextError` makes the next non-GET fail with that response; `unreachable`
 * makes every request reject like a network failure. `holdNext()` makes the
 * next non-GET wait (recorded, but not answered) until its `release()` is
 * called, to observe the screen before the API answers.
 *
 * `loanBalances` (bill id -> remaining balance in cents) makes those bills
 * installment bills: their lines get installment figures, marking one paid
 * lowers the balance by min(amount, balance), stepping back restores it, and
 * an amount change while it stays paid is a 409, like the API.
 */
export function installFakeMonthsApi(
  initial: Record<string, { lines?: Line[]; income?: IncomeEntry[] }> = {},
  template: Line[] = [],
  loanBalances: Record<number, number> = {},
) {
  const loans: Loans = { balances: { ...loanBalances }, applied: {} }
  const api = {
    loans,
    months: Object.fromEntries(
      Object.entries(initial).map(([ym, m]) => [ym, { lines: [...(m.lines ?? [])], income: [...(m.income ?? [])] }]),
    ) as Record<string, StoredMonth>,
    requests: [] as RecordedRequest[],
    nextError: null as null | { status: number; body: unknown },
    unreachable: false,
    nextId: 1000,
    held: null as null | Promise<void>,
    /** Holds the next non-GET until the returned release() is called. */
    holdNext() {
      let release!: () => void
      api.held = new Promise<void>((resolve) => {
        release = resolve
      })
      return { release }
    },
    get mutations() {
      return api.requests.filter((r) => r.method !== 'GET')
    },
  }

  const fetchMock = vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET'
    const reqBody = typeof init.body === 'string' ? JSON.parse(init.body) : undefined
    api.requests.push({ method, url, body: reqBody })

    if (method !== 'GET' && api.held) {
      const held = api.held
      api.held = null
      await held
    }
    if (api.unreachable) throw new TypeError('Failed to fetch')
    if (method !== 'GET' && api.nextError) {
      const { status, body: errorBody } = api.nextError
      api.nextError = null
      return jsonResponse(status, errorBody)
    }

    const { pathname } = new URL(url, 'http://localhost')
    if (pathname === '/api/months' && method === 'GET') {
      return jsonResponse(200, { months: Object.keys(api.months).sort().reverse() })
    }
    if (pathname === '/api/months' && method === 'POST') {
      const ym = reqBody.month as string
      if (api.months[ym]) return jsonResponse(409, { error: `budget month ${ym} already exists` })
      api.months[ym] = { lines: template.map((l) => ({ ...l })), income: [] }
      return jsonResponse(201, body(ym, api.months[ym], loans))
    }

    const linesMatch = pathname.match(/^\/api\/months\/([^/]+)\/lines$/)
    if (linesMatch && method === 'POST') {
      const stored = api.months[linesMatch[1]]
      if (!stored) return jsonResponse(404, { error: 'budget month not found' })
      const line: Line = {
        id: api.nextId++,
        billId: null,
        name: reqBody.name,
        amountCents: reqBody.amountCents,
        dueDay: reqBody.dueDay ?? (reqBody.half === 'first' ? 1 : 15),
        half: reqBody.half,
        payLink: reqBody.payLink ?? null,
        countsTowardLeftover: reqBody.countsTowardLeftover ?? true,
        status: 'due',
        installment: null,
      }
      stored.lines.push(line)
      return jsonResponse(201, line)
    }

    const lineMatch = pathname.match(/^\/api\/months\/([^/]+)\/lines\/(\d+)(\/half)?$/)
    if (lineMatch) {
      const stored = api.months[lineMatch[1]]
      if (!stored) return jsonResponse(404, { error: 'budget month not found' })
      const index = stored.lines.findIndex((l) => l.id === Number(lineMatch[2]))
      if (index < 0) return jsonResponse(404, { error: 'budget line not found' })
      const line = { ...stored.lines[index] }
      if (lineMatch[3] && method === 'PUT') {
        line.half = reqBody.half
        stored.lines[index] = line
        return jsonResponse(200, withInstallment(line, loans))
      }
      if (method === 'PATCH') {
        const loan = line.billId !== null && loans.balances[line.billId] !== undefined
        const staysPaid = line.status === 'paid' && (reqBody.status ?? 'paid') === 'paid'
        if (loan && staysPaid && reqBody.amountCents !== undefined && reqBody.amountCents !== line.amountCents) {
          return jsonResponse(409, { error: 'step the line back from paid before changing its amount' })
        }
        const before = line.status
        if (reqBody.status !== undefined) line.status = reqBody.status
        if (reqBody.amountCents !== undefined) line.amountCents = reqBody.amountCents
        if (loan) {
          const billId = line.billId!
          if (before !== 'paid' && line.status === 'paid') {
            const applied = Math.min(line.amountCents, loans.balances[billId])
            loans.balances[billId] -= applied
            loans.applied[line.id] = { applied, after: loans.balances[billId] }
          } else if (before === 'paid' && line.status !== 'paid') {
            loans.balances[billId] += loans.applied[line.id]?.applied ?? 0
            delete loans.applied[line.id]
          }
        }
        stored.lines[index] = line
        return jsonResponse(200, withInstallment(line, loans))
      }
      if (line.billId !== null) return jsonResponse(409, { error: 'budget line is copied from a bill' })
      if (method === 'PUT') {
        Object.assign(line, {
          name: reqBody.name,
          amountCents: reqBody.amountCents,
          dueDay: reqBody.dueDay ?? (line.half === 'first' ? 1 : 15),
          payLink: reqBody.payLink ?? null,
          countsTowardLeftover: reqBody.countsTowardLeftover ?? true,
        })
        stored.lines[index] = line
        return jsonResponse(200, line)
      }
      if (method === 'DELETE') {
        stored.lines.splice(index, 1)
        return new Response(null, { status: 204 })
      }
      return jsonResponse(405, { error: 'method not allowed' })
    }

    const match = pathname.match(/^\/api\/months\/([^/]+)(?:\/income(?:\/(\d+))?)?$/)
    if (!match) return jsonResponse(404, { error: 'not found' })
    const [, ym, idText] = match
    const stored = api.months[ym]
    if (!stored) return jsonResponse(404, { error: 'budget month not found' })
    const isIncome = pathname.includes('/income')

    if (!isIncome && method === 'GET') return jsonResponse(200, body(ym, stored, loans))
    if (isIncome && !idText && method === 'POST') {
      const entry: IncomeEntry = { id: api.nextId++, half: reqBody.half, amountCents: reqBody.amountCents, label: reqBody.label ?? null }
      stored.income.push(entry)
      return jsonResponse(201, entry)
    }
    const index = stored.income.findIndex((e) => e.id === Number(idText))
    if (index < 0) return jsonResponse(404, { error: 'income entry not found' })
    if (method === 'PUT') {
      stored.income[index] = { ...stored.income[index], amountCents: reqBody.amountCents, label: reqBody.label ?? null }
      return jsonResponse(200, stored.income[index])
    }
    if (method === 'DELETE') {
      stored.income.splice(index, 1)
      return new Response(null, { status: 204 })
    }
    return jsonResponse(405, { error: 'method not allowed' })
  })

  vi.stubGlobal('fetch', fetchMock)
  return api
}
