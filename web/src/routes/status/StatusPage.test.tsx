import { screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { jsonResponse, renderRoute } from '@/test/render'

describe('StatusPage', () => {
  it('shows a loading state, then API: OK and Database: OK', async () => {
    let resolve!: (r: Response) => void
    vi.stubGlobal('fetch', vi.fn(() => new Promise<Response>((r) => (resolve = r))))

    renderRoute('/status')

    expect(await screen.findByRole('status')).toHaveTextContent('Checking the API')
    resolve(jsonResponse(200, { status: 'ok', db: 'ok' }))

    expect(await screen.findByText('API: OK')).toBeInTheDocument()
    expect(screen.getByText('Database: OK')).toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
    expect(fetch).toHaveBeenCalledWith('/api/health', expect.anything())
  })

  it('on 503 shows API: OK and a database error', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(jsonResponse(503, { error: 'database unavailable' })))

    renderRoute('/status')

    expect(await screen.findByText('API: OK')).toBeInTheDocument()
    expect(screen.getByText('Database: error')).toBeInTheDocument()
    expect(screen.getByText('database unavailable')).toBeInTheDocument()
    expect(screen.queryByText('Database: OK')).not.toBeInTheDocument()
  })

  it('on a network failure says the API cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    renderRoute('/status')

    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot reach the API.')
    expect(screen.queryByText('API: OK')).not.toBeInTheDocument()
  })

  it('on any other error (e.g. a proxy 502) says the API cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('Bad Gateway', { status: 502 })))

    renderRoute('/status')

    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot reach the API.')
  })
})
