import { vi } from 'vitest'
import type { Bill, BillInput } from '@/api/bills'
import { jsonResponse } from './render'

export type RecordedRequest = { method: string; url: string; body: unknown }

/** A bill with sensible defaults, for test data. */
export function makeBill(overrides: Partial<Bill> & { id: number }): Bill {
  return {
    name: `Bill ${overrides.id}`,
    amountCents: 1000,
    kind: 'monthly',
    dueDay: 1,
    dueMonth: null,
    half: 'first',
    payLink: null,
    countsTowardLeftover: true,
    remainingBalanceCents: null,
    endDate: null,
    active: true,
    ...overrides,
  }
}

const halfRank = { first: 0, second: 1 }

function apiOrder(a: Bill, b: Bill) {
  return (
    halfRank[a.half] - halfRank[b.half] ||
    a.dueDay - b.dueDay ||
    b.amountCents - a.amountCents ||
    a.name.toLowerCase().localeCompare(b.name.toLowerCase()) ||
    a.id - b.id
  )
}

/**
 * Replaces fetch with an in-memory /api/bills that behaves like the real API
 * (list order, includeArchived, create/update/archive/unarchive). Every request
 * is recorded. Set `nextError` to make the next POST/PUT fail with that response.
 */
export function installFakeBillsApi(initial: Bill[] = []) {
  const api = {
    bills: initial.map((b) => ({ ...b })),
    requests: [] as RecordedRequest[],
    nextError: null as null | { status: number; body: unknown },
    nextId: Math.max(0, ...initial.map((b) => b.id)) + 1,
    get mutations() {
      return api.requests.filter((r) => r.method !== 'GET')
    },
  }

  const fetchMock = vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET'
    const body = typeof init.body === 'string' ? JSON.parse(init.body) : undefined
    api.requests.push({ method, url, body })

    if (method !== 'GET' && api.nextError) {
      const { status, body: errorBody } = api.nextError
      api.nextError = null
      return jsonResponse(status, errorBody)
    }

    const { pathname, searchParams } = new URL(url, 'http://localhost')
    const match = pathname.match(/^\/api\/bills(?:\/(\d+)(?:\/(archive|unarchive))?)?$/)
    if (!match) return jsonResponse(404, { error: 'not found' })
    const id = match[1] ? Number(match[1]) : undefined
    const action = match[2]

    if (id === undefined && method === 'GET') {
      const includeArchived = searchParams.get('includeArchived') === 'true'
      const bills = api.bills.filter((b) => includeArchived || b.active).sort(apiOrder)
      return jsonResponse(200, { bills })
    }
    if (id === undefined && method === 'POST') {
      const input = body as BillInput
      const bill: Bill = {
        ...input,
        half: input.half ?? (input.dueDay <= 14 ? 'first' : 'second'),
        id: api.nextId++,
        active: true,
      }
      api.bills.push(bill)
      return jsonResponse(201, bill)
    }

    const index = api.bills.findIndex((b) => b.id === id)
    if (index < 0) return jsonResponse(404, { error: 'bill not found' })
    if (!action && method === 'PUT') {
      api.bills[index] = { ...(body as BillInput), id: id!, active: api.bills[index].active }
      return jsonResponse(200, api.bills[index])
    }
    if (action && method === 'POST') {
      api.bills[index] = { ...api.bills[index], active: action === 'unarchive' }
      return jsonResponse(200, api.bills[index])
    }
    if (!action && method === 'GET') return jsonResponse(200, api.bills[index])
    return jsonResponse(405, { error: 'method not allowed' })
  })

  vi.stubGlobal('fetch', fetchMock)
  return api
}
