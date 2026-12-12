import { screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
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
})
