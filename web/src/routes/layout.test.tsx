import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { installFakeBillsApi } from '@/test/fakeBillsApi'
import { jsonResponse, renderRoute } from '@/test/render'

describe('Layout', () => {
  it('renders the Budgeteer header around the home page', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { status: 'ok', db: 'ok' })))

    renderRoute('/')

    expect(screen.getByRole('banner')).toHaveTextContent('Budgeteer')
    expect(await screen.findByText('API: OK')).toBeInTheDocument()
  })

  it('keeps the header on an unknown client route', () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { status: 'ok', db: 'ok' })))

    renderRoute('/anything/deep')

    expect(screen.getByRole('banner')).toHaveTextContent('Budgeteer')
    expect(screen.getByText('Page not found.')).toBeInTheDocument()
  })

  it('has a Bills link in the header that opens the Bills screen', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(200, { status: 'ok', db: 'ok' })))
    renderRoute('/')

    const link = within(screen.getByRole('banner')).getByRole('link', { name: 'Bills' })
    expect(link).toHaveAttribute('href', '/bills')

    installFakeBillsApi([])
    await userEvent.setup().click(link)
    expect(await screen.findByRole('heading', { level: 1, name: 'Bills' })).toBeInTheDocument()
    expect(link).toHaveAttribute('aria-current', 'page')
  })
})
