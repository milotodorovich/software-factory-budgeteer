import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { BillHistory } from '@/api/bills'
import { makeBill } from '@/test/fakeBillsApi'
import { jsonResponse, renderRoute } from '@/test/render'

const internet = makeBill({ id: 7, name: 'Internet', amountCents: 8000, dueDay: 20, half: 'second' })

const history: BillHistory = {
  bill: internet,
  lines: [
    { month: '2026-12', lineId: 30, amountCents: 7500, half: 'first', dueDay: 20, status: 'submitted' },
    { month: '2026-11', lineId: 20, amountCents: 6000, half: 'second', dueDay: 20, status: 'paid' },
    { month: '2026-02', lineId: 10, amountCents: 8000, half: 'second', dueDay: 20, status: 'due' },
  ],
}

function stubFetch(...responses: Response[]) {
  const fetchMock = vi.fn()
  for (const r of responses) fetchMock.mockResolvedValueOnce(r)
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

describe('BillHistoryPage', () => {
  it("shows the bill's name, its default amount and one row per month, newest first", async () => {
    const fetchMock = stubFetch(jsonResponse(200, history))
    renderRoute('/bills/7/history')

    expect(await screen.findByRole('heading', { level: 1, name: 'Internet' })).toBeInTheDocument()
    expect(fetchMock.mock.calls[0][0]).toBe('/api/bills/7/history')
    expect(screen.getByText(/^Default amount/)).toHaveTextContent(/^Default amount \$80\.00/)

    const table = screen.getByRole('table')
    expect(within(within(table).getAllByRole('row')[0]).getAllByRole('columnheader').map((h) => h.textContent)).toEqual(
      ['Month', 'Half', 'Due day', 'Amount', 'Status'],
    )
    const rows = within(table).getAllByRole('row').slice(1)
    expect(rows.map((r) => r.textContent)).toEqual([
      'December 2026First half20th$75.00Submitted',
      'November 2026Second half20th$60.00Paid',
      'February 2026Second half20th$80.00Due',
    ])
  })

  it('shows each status with its colour token and links each month to its Month screen', async () => {
    stubFetch(jsonResponse(200, history))
    renderRoute('/bills/7/history')

    const table = await screen.findByRole('table')
    const rows = within(table).getAllByRole('row').slice(1)
    const badges = rows.map((r) => r.querySelector('[data-status]')!)
    expect(badges.map((b) => b.getAttribute('data-status'))).toEqual(['submitted', 'paid', 'due'])
    expect(badges[0]).toHaveClass('bg-status-submitted')
    expect(badges[1]).toHaveClass('bg-status-paid')
    expect(badges[2]).toHaveClass('bg-status-due')
    expect(within(rows[0]).getByRole('link', { name: 'December 2026' })).toHaveAttribute('href', '/months/2026-12')
  })

  it('marks an archived bill', async () => {
    stubFetch(jsonResponse(200, { ...history, bill: { ...internet, active: false } }))
    renderRoute('/bills/7/history')
    expect(await screen.findByText('Archived')).toBeInTheDocument()
  })

  it('a bill never copied says so', async () => {
    stubFetch(jsonResponse(200, { bill: internet, lines: [] }))
    renderRoute('/bills/7/history')

    expect(await screen.findByText('Not copied into any budget month yet.')).toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1, name: 'Internet' })).toBeInTheDocument()
    expect(screen.queryByRole('table')).not.toBeInTheDocument()
  })

  it('an unknown bill (404) shows Bill not found with a link back to Bills', async () => {
    stubFetch(jsonResponse(404, { error: 'bill not found' }))
    renderRoute('/bills/999999/history')

    expect(await screen.findByText('Bill not found.')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: 'Back to Bills' })).toHaveAttribute('href', '/bills')
  })

  it('a non-numeric id shows the not-found page without calling the API', () => {
    const fetchMock = stubFetch()
    renderRoute('/bills/abc/history')
    expect(screen.getByText('Page not found.')).toBeInTheDocument()
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('shows a loading status, then an alert with Try again on failure', async () => {
    let answer!: (r: Response) => void
    const fetchMock = vi.fn()
    fetchMock.mockReturnValueOnce(new Promise<Response>((resolve) => (answer = resolve)))
    fetchMock.mockResolvedValueOnce(jsonResponse(200, history))
    vi.stubGlobal('fetch', fetchMock)
    renderRoute('/bills/7/history')

    expect(screen.getByRole('status')).toHaveTextContent("Loading the bill's history…")
    answer(jsonResponse(500, { error: 'internal error' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Could not load the bill's history.")
    await userEvent.setup().click(within(alert).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('table')).toBeInTheDocument()
  })
})
