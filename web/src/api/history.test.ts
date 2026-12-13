import { describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '@/test/render'
import { listHistory, type MonthSummary } from './history'

const totals = { billsCents: 100, countedCents: 100, incomeCents: 50, leftoverCents: -50 }
const summary: MonthSummary = { month: '2026-12', halves: { first: totals, second: totals }, totals }

describe('history API functions', () => {
  it('listHistory GETs /api/history and unwraps the months', async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, { months: [summary] }))
    vi.stubGlobal('fetch', fetchMock)
    await expect(listHistory()).resolves.toEqual([summary])
    const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
    expect(url).toBe('/api/history')
    expect(init.method ?? 'GET').toBe('GET')
  })

  it('listHistory throws an ApiError on failure', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(500, { error: 'internal error' })))
    await expect(listHistory()).rejects.toMatchObject({ name: 'ApiError', status: 500, message: 'internal error' })
  })
})
