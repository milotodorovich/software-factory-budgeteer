import { describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '@/test/render'
import { ApiError } from './client'
import {
  createIncome,
  createMonth,
  createOneOff,
  deleteIncome,
  deleteOneOff,
  getMonth,
  listMonths,
  moveLine,
  updateIncome,
  updateLine,
  updateOneOff,
  type BudgetMonth,
} from './months'

const zero = { billsCents: 0, countedCents: 0, incomeCents: 0, leftoverCents: 0 }
const month: BudgetMonth = {
  month: '2026-12',
  halves: { first: { lines: [], income: [], totals: zero }, second: { lines: [], income: [], totals: zero } },
  totals: zero,
}

function stubFetch(response: Response) {
  const fetchMock = vi.fn().mockResolvedValue(response)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function call(fetchMock: ReturnType<typeof vi.fn>) {
  const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
  return { url, method: init.method ?? 'GET', body: init.body as string | undefined }
}

describe('months API functions', () => {
  it('listMonths GETs /api/months and unwraps the list', async () => {
    const fetchMock = stubFetch(jsonResponse(200, { months: ['2026-12', '2026-11'] }))
    await expect(listMonths()).resolves.toEqual(['2026-12', '2026-11'])
    expect(call(fetchMock)).toMatchObject({ url: '/api/months', method: 'GET' })
  })

  it('getMonth GETs /api/months/:ym', async () => {
    const fetchMock = stubFetch(jsonResponse(200, month))
    await expect(getMonth('2026-12')).resolves.toEqual(month)
    expect(call(fetchMock).url).toBe('/api/months/2026-12')
  })

  it('getMonth exposes a 404 as absent (null), not an error', async () => {
    stubFetch(jsonResponse(404, { error: 'budget month not found' }))
    await expect(getMonth('2026-12')).resolves.toBeNull()
  })

  it('getMonth throws other errors, and a network failure', async () => {
    stubFetch(jsonResponse(500, { error: 'internal error' }))
    await expect(getMonth('2026-12')).rejects.toBeInstanceOf(ApiError)
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    const error = await getMonth('2026-12').catch((e: unknown) => e)
    expect((error as ApiError).status).toBeNull()
  })

  it('createMonth POSTs {month}', async () => {
    const fetchMock = stubFetch(jsonResponse(201, month))
    await expect(createMonth('2026-12')).resolves.toEqual(month)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months', method: 'POST' })
    expect(JSON.parse(c.body!)).toEqual({ month: '2026-12' })
  })

  it('createMonth throws a 409 with its status', async () => {
    stubFetch(jsonResponse(409, { error: 'budget month 2026-12 already exists' }))
    const error = await createMonth('2026-12').catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(409)
  })

  it('createIncome POSTs to /api/months/:ym/income', async () => {
    const entry = { id: 3, half: 'first', amountCents: 500, label: null }
    const fetchMock = stubFetch(jsonResponse(201, entry))
    await expect(createIncome('2026-12', { half: 'first', amountCents: 500, label: null })).resolves.toEqual(entry)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months/2026-12/income', method: 'POST' })
    expect(JSON.parse(c.body!)).toEqual({ half: 'first', amountCents: 500, label: null })
  })

  it('updateIncome PUTs amount and label to /api/months/:ym/income/:id', async () => {
    const fetchMock = stubFetch(jsonResponse(200, { id: 3, half: 'first', amountCents: 9, label: 'x' }))
    await updateIncome('2026-12', 3, { amountCents: 9, label: 'x' })
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months/2026-12/income/3', method: 'PUT' })
    expect(JSON.parse(c.body!)).toEqual({ amountCents: 9, label: 'x' })
  })

  it('deleteIncome DELETEs and accepts a 204 with no body', async () => {
    const fetchMock = stubFetch(new Response(null, { status: 204 }))
    await expect(deleteIncome('2026-12', 3)).resolves.toBeUndefined()
    expect(call(fetchMock)).toMatchObject({ url: '/api/months/2026-12/income/3', method: 'DELETE', body: undefined })
  })

  it('updateLine PATCHes status and/or amount to /api/months/:ym/lines/:id', async () => {
    const line = {
      id: 7, billId: 2, name: 'Card', amountCents: 12345, dueDay: 5, half: 'first',
      payLink: null, countsTowardLeftover: true, status: 'submitted',
      installment: { paymentCents: 12345, balanceAfterCents: 87655, capped: false },
    }
    for (const patch of [{ status: 'submitted' as const }, { amountCents: 12345 }, { status: 'paid' as const, amountCents: 0 }]) {
      const fetchMock = stubFetch(jsonResponse(200, line))
      await expect(updateLine('2026-12', 7, patch)).resolves.toEqual(line)
      const c = call(fetchMock)
      expect(c).toMatchObject({ url: '/api/months/2026-12/lines/7', method: 'PATCH' })
      expect(JSON.parse(c.body!)).toEqual(patch)
    }
  })

  it('updateLine throws the API error message', async () => {
    stubFetch(jsonResponse(404, { error: 'budget line not found' }))
    const error = await updateLine('2026-12', 99, { status: 'paid' }).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).message).toBe('budget line not found')
    expect((error as ApiError).status).toBe(404)
  })

  const oneOff = {
    id: 21, billId: null, name: 'Gift', amountCents: 2500, dueDay: 15, half: 'second',
    payLink: null, countsTowardLeftover: true, status: 'due', installment: null,
  }

  it('createOneOff POSTs the one-off to /api/months/:ym/lines', async () => {
    const fetchMock = stubFetch(jsonResponse(201, oneOff))
    const input = {
      half: 'second' as const, name: 'Gift', amountCents: 2500, dueDay: null,
      payLink: null, countsTowardLeftover: true,
    }
    await expect(createOneOff('2026-12', input)).resolves.toEqual(oneOff)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months/2026-12/lines', method: 'POST' })
    expect(JSON.parse(c.body!)).toEqual(input)
  })

  it('updateOneOff PUTs the editable fields to /api/months/:ym/lines/:id', async () => {
    const fetchMock = stubFetch(jsonResponse(200, oneOff))
    const input = { name: 'Gift', amountCents: 2500, dueDay: 18, payLink: 'https://x.example.com', countsTowardLeftover: false }
    await expect(updateOneOff('2026-12', 21, input)).resolves.toEqual(oneOff)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months/2026-12/lines/21', method: 'PUT' })
    expect(JSON.parse(c.body!)).toEqual(input)
  })

  it('deleteOneOff DELETEs /api/months/:ym/lines/:id and accepts a 204', async () => {
    const fetchMock = stubFetch(new Response(null, { status: 204 }))
    await expect(deleteOneOff('2026-12', 21)).resolves.toBeUndefined()
    expect(call(fetchMock)).toMatchObject({ url: '/api/months/2026-12/lines/21', method: 'DELETE', body: undefined })
  })

  it('deleteOneOff throws a 409 for a copied line', async () => {
    stubFetch(jsonResponse(409, { error: 'budget line is copied from a bill' }))
    const error = await deleteOneOff('2026-12', 7).catch((e: unknown) => e)
    expect((error as ApiError).status).toBe(409)
  })

  it('moveLine PUTs {half} to /api/months/:ym/lines/:id/half', async () => {
    const fetchMock = stubFetch(jsonResponse(200, { ...oneOff, half: 'first' }))
    await expect(moveLine('2026-12', 21, 'first')).resolves.toMatchObject({ half: 'first' })
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/months/2026-12/lines/21/half', method: 'PUT' })
    expect(JSON.parse(c.body!)).toEqual({ half: 'first' })
  })
})
