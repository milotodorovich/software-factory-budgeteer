import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { MonthSummary } from '@/api/history'
import type { Totals } from '@/api/months'
import { installFakeMonthsApi } from '@/test/fakeMonthsApi'
import { jsonResponse, renderRoute } from '@/test/render'

const t = (incomeCents: number, billsCents: number, leftoverCents: number): Totals => ({
  incomeCents,
  billsCents,
  // Deliberately not derivable from the others: the screen must show the API's figures.
  countedCents: 1,
  leftoverCents,
})

const months: MonthSummary[] = [
  { month: '2026-12', halves: { first: t(100000, 181500, -156500), second: t(1000, 92500, -91500) }, totals: t(101000, 274000, -248000) },
  { month: '2026-11', halves: { first: t(250000, 150000, 100000), second: t(250000, 6000, 244000) }, totals: t(500000, 156000, 344000) },
  { month: '2026-02', halves: { first: t(0, 0, 0), second: t(0, 0, 0) }, totals: t(0, 0, 0) },
]

function stubHistory(...responses: Response[]) {
  const fetchMock = vi.fn()
  for (const r of responses) fetchMock.mockResolvedValueOnce(r)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function cells(row: HTMLElement) {
  return within(row).getAllByRole('cell').map((c) => c.textContent)
}

describe('HistoryPage', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 12))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('lists every month newest first with each half and the month, as the API sent them', async () => {
    const fetchMock = stubHistory(jsonResponse(200, { months }))
    renderRoute('/history')

    const table = await screen.findByRole('table')
    expect(fetchMock.mock.calls[0][0]).toBe('/api/history')
    const rows = within(table).getAllByRole('row').slice(2)
    expect(rows.map((r) => within(r).getByRole('rowheader').textContent)).toEqual([
      'December 2026',
      'November 2026',
      'February 2026',
    ])
    expect(cells(rows[1])).toEqual([
      '$2,500.00', '$1,500.00', '$1,000.00',
      '$2,500.00', '$60.00', '$2,440.00',
      '$5,000.00', '$1,560.00', '$3,440.00',
    ])
    expect(cells(rows[2])).toEqual(Array(9).fill('$0.00'))
  })

  it('has column groups for the first half, the second half and the month', async () => {
    stubHistory(jsonResponse(200, { months }))
    renderRoute('/history')

    const table = await screen.findByRole('table')
    const [groups, figures] = within(table).getAllByRole('row')
    expect(within(groups).getAllByRole('columnheader').map((h) => h.textContent)).toEqual([
      'Month', 'First half', 'Second half', 'Month',
    ])
    expect(within(figures).getAllByRole('columnheader').map((h) => h.getAttribute('aria-label'))).toEqual([
      'First half: Income total', 'First half: Bills total', 'First half: Leftover',
      'Second half: Income total', 'Second half: Bills total', 'Second half: Leftover',
      'Month: Income total', 'Month: Bills total', 'Month: Leftover',
    ])
  })

  it('marks a negative leftover with the destructive colour, and only leftovers', async () => {
    stubHistory(jsonResponse(200, { months }))
    renderRoute('/history')

    const table = await screen.findByRole('table')
    const december = within(table).getAllByRole('row')[2]
    const [, , firstLeftover, , , secondLeftover, , , monthLeftover] = within(december).getAllByRole('cell')
    for (const cell of [firstLeftover, secondLeftover, monthLeftover]) {
      expect(cell).toHaveAttribute('data-negative', 'true')
      expect(cell).toHaveClass('text-destructive')
    }
    expect(monthLeftover).toHaveTextContent('-$2,480.00')
    const november = within(table).getAllByRole('row')[3]
    expect(within(november).getAllByRole('cell').filter((c) => c.hasAttribute('data-negative'))).toHaveLength(0)
  })

  it('scrolls the table sideways rather than overflowing the page', async () => {
    stubHistory(jsonResponse(200, { months }))
    renderRoute('/history')
    const table = await screen.findByRole('table')
    expect(table.parentElement).toHaveClass('overflow-x-auto')
  })

  it('each month links to its Month screen', async () => {
    stubHistory(jsonResponse(200, { months }))
    renderRoute('/history')

    const link = await screen.findByRole('link', { name: 'November 2026' })
    expect(link).toHaveAttribute('href', '/months/2026-11')
    expect(screen.getByRole('link', { name: 'December 2026' })).toHaveAttribute('href', '/months/2026-12')

    installFakeMonthsApi({ '2026-11': { lines: [], income: [] } })
    await userEvent.setup().click(link)
    expect(await screen.findByRole('heading', { level: 1, name: 'November 2026' })).toBeInTheDocument()
    expect(await screen.findByRole('region', { name: 'Month totals' })).toBeInTheDocument()
  })

  it('with no months shows an empty state linking to the current month', async () => {
    stubHistory(jsonResponse(200, { months: [] }))
    renderRoute('/history')

    expect(await screen.findByText('No budget months yet.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Go to December 2026' })).toHaveAttribute('href', '/months/2026-12')
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('shows a loading status, then an alert with Try again on failure, then the table', async () => {
    let fail!: (r: Response) => void
    const fetchMock = vi.fn()
    fetchMock.mockReturnValueOnce(new Promise<Response>((resolve) => (fail = resolve)))
    fetchMock.mockResolvedValueOnce(jsonResponse(200, { months }))
    vi.stubGlobal('fetch', fetchMock)
    renderRoute('/history')

    expect(screen.getByRole('status')).toHaveTextContent('Loading the history…')
    fail(jsonResponse(500, { error: 'internal error' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not load the history.')
    expect(alert).toHaveTextContent('internal error')
    await userEvent.setup().click(within(alert).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('table')).toBeInTheDocument()
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('says to check the API when it cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))
    renderRoute('/history')
    expect(await screen.findByRole('alert')).toHaveTextContent('Check that the API is running.')
  })
})
