import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { installFakeBillsApi } from '@/test/fakeBillsApi'
import { installFakeMonthsApi } from '@/test/fakeMonthsApi'
import { jsonResponse, renderRoute } from '@/test/render'

describe('Layout', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 12))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('renders the Budgeteer header around the Month screen', async () => {
    installFakeMonthsApi()

    renderRoute('/')

    expect(screen.getByRole('banner')).toHaveTextContent('Budgeteer')
    expect(await screen.findByText('No budget month for December 2026 yet.')).toBeInTheDocument()
  })

  it('keeps the header on an unknown client route', () => {
    installFakeMonthsApi()

    renderRoute('/anything/deep')

    expect(screen.getByRole('banner')).toHaveTextContent('Budgeteer')
    expect(screen.getByText('Page not found.')).toBeInTheDocument()
  })

  it('has Month, History, Bills and Status links in the header', async () => {
    installFakeMonthsApi()
    renderRoute('/')

    const nav = within(screen.getByRole('navigation', { name: 'Main' }))
    expect(nav.getAllByRole('link').map((l) => l.textContent)).toEqual(['Month', 'History', 'Bills', 'Status'])
    const month = nav.getByRole('link', { name: 'Month' })
    expect(month).toHaveAttribute('href', '/')
    expect(month).toHaveAttribute('aria-current', 'page')
    expect(nav.getByRole('link', { name: 'Bills' })).toHaveAttribute('href', '/bills')
    expect(nav.getByRole('link', { name: 'Status' })).toHaveAttribute('href', '/status')

    installFakeBillsApi([])
    await userEvent.setup().click(nav.getByRole('link', { name: 'Bills' }))
    expect(await screen.findByRole('heading', { level: 1, name: 'Bills' })).toBeInTheDocument()
    expect(nav.getByRole('link', { name: 'Bills' })).toHaveAttribute('aria-current', 'page')
    expect(month).not.toHaveAttribute('aria-current')
  })

  it('the History link goes to /history and is marked current there', async () => {
    installFakeMonthsApi()
    renderRoute('/')
    const nav = within(screen.getByRole('navigation', { name: 'Main' }))
    const history = nav.getByRole('link', { name: 'History' })
    expect(history).toHaveAttribute('href', '/history')
    expect(history).not.toHaveAttribute('aria-current')

    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { months: [] })))
    await userEvent.setup().click(history)
    expect(await screen.findByRole('heading', { level: 1, name: 'History' })).toBeInTheDocument()
    expect(history).toHaveAttribute('aria-current', 'page')
    expect(nav.getByRole('link', { name: 'Month' })).not.toHaveAttribute('aria-current')
    expect(nav.getByRole('link', { name: 'Bills' })).not.toHaveAttribute('aria-current')
  })

  it('marks Month as current on /months/:ym', () => {
    installFakeMonthsApi()
    renderRoute('/months/2026-03')
    expect(within(screen.getByRole('banner')).getByRole('link', { name: 'Month' })).toHaveAttribute('aria-current', 'page')
  })

  it('the Status link opens the API health page', async () => {
    installFakeMonthsApi()
    renderRoute('/')
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { status: 'ok', db: 'ok' })))
    await userEvent.setup().click(within(screen.getByRole('banner')).getByRole('link', { name: 'Status' }))
    expect(await screen.findByText('API: OK')).toBeInTheDocument()
  })
})
