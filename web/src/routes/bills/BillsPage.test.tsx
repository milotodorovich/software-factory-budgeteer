import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { installFakeBillsApi, makeBill } from '@/test/fakeBillsApi'
import { jsonResponse, renderRoute } from '@/test/render'

function section(title: string) {
  return screen.getByRole('region', { name: title })
}

function rowNames(region: HTMLElement) {
  return within(region)
    .getAllByRole('listitem')
    .map((li) => li.querySelector('.font-medium')?.textContent)
}

describe('BillsPage', () => {
  it('groups bills into First half then Second half, in API order', async () => {
    installFakeBillsApi([
      makeBill({ id: 1, name: 'Phone', dueDay: 20, half: 'second' }),
      makeBill({ id: 2, name: 'Rent', dueDay: 1, half: 'first' }),
      makeBill({ id: 3, name: 'Card paid early', dueDay: 28, half: 'first' }),
      makeBill({ id: 4, name: 'Internet', dueDay: 15, half: 'second' }),
      makeBill({ id: 5, name: 'water', dueDay: 5, half: 'first' }),
      makeBill({ id: 6, name: 'Electric', dueDay: 5, half: 'first' }),
    ])
    renderRoute('/bills')

    const first = await screen.findByRole('region', { name: 'First half' })
    const second = section('Second half')
    expect(first.compareDocumentPosition(second) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(rowNames(first)).toEqual(['Rent', 'Electric', 'water', 'Card paid early'])
    expect(rowNames(second)).toEqual(['Internet', 'Phone'])
  })

  it('orders each half by due day, then amount (largest first), then name ignoring case, then id', async () => {
    installFakeBillsApi([
      makeBill({ id: 1, name: 'Phone', dueDay: 3, amountCents: 9000 }),
      makeBill({ id: 2, name: 'Gym', dueDay: 1, amountCents: 5000 }),
      makeBill({ id: 3, name: 'Rent', dueDay: 1, amountCents: 150000 }),
      makeBill({ id: 4, name: 'Banana', dueDay: 7, amountCents: 1000 }),
      makeBill({ id: 5, name: 'apple', dueDay: 7, amountCents: 1000 }),
      makeBill({ id: 7, name: 'Water', dueDay: 9, amountCents: 2000 }),
      makeBill({ id: 6, name: 'Water', dueDay: 9, amountCents: 2000, payLink: 'https://water.example.com' }),
      // annual: dueDay counts, dueMonth does not
      makeBill({ id: 8, name: 'Insurance', kind: 'annual', dueDay: 20, dueMonth: 1, amountCents: 90000, half: 'second' }),
      makeBill({ id: 9, name: 'Domain', kind: 'annual', dueDay: 15, dueMonth: 12, amountCents: 100, half: 'second' }),
      // installment: amountCents counts, not the remaining balance
      makeBill({
        id: 10,
        name: 'Car loan',
        kind: 'installment',
        dueDay: 20,
        amountCents: 12000,
        remainingBalanceCents: 9000000,
        endDate: '2030-01-10',
        half: 'second',
      }),
      makeBill({ id: 11, name: 'Internet', dueDay: 20, amountCents: 30000, half: 'second' }),
    ])
    renderRoute('/bills')

    const first = await screen.findByRole('region', { name: 'First half' })
    expect(rowNames(first)).toEqual(['Rent', 'Gym', 'Phone', 'apple', 'Banana', 'Water', 'Water'])
    const waters = within(first).getAllByRole('listitem').slice(5)
    // full tie: id 6 (with the pay link) before id 7
    expect(within(waters[0]).queryByRole('link', { name: /pay/i })).toBeInTheDocument()
    expect(within(waters[1]).queryByRole('link', { name: /pay/i })).not.toBeInTheDocument()
    expect(rowNames(section('Second half'))).toEqual(['Domain', 'Insurance', 'Internet', 'Car loan'])
  })

  it('renders bills exactly in the order the API returns (no client-side sorting)', async () => {
    const bills = [
      makeBill({ id: 1, name: 'Zed', dueDay: 9, amountCents: 1 }),
      makeBill({ id: 2, name: 'Alpha', dueDay: 1, amountCents: 99999 }),
      makeBill({ id: 3, name: 'Mid', dueDay: 5, amountCents: 500 }),
    ]
    vi.stubGlobal('fetch', vi.fn(async () => jsonResponse(200, { bills })))
    renderRoute('/bills')

    const first = await screen.findByRole('region', { name: 'First half' })
    expect(rowNames(first)).toEqual(['Zed', 'Alpha', 'Mid'])
  })

  it('hides a half with no bills', async () => {
    installFakeBillsApi([makeBill({ id: 1, name: 'Phone', dueDay: 20, half: 'second' })])
    renderRoute('/bills')

    expect(await screen.findByRole('region', { name: 'Second half' })).toBeInTheDocument()
    expect(screen.queryByRole('region', { name: 'First half' })).not.toBeInTheDocument()
    expect(screen.queryByText('First half')).not.toBeInTheDocument()
  })

  it('shows name, dollars, due date, pay link and the leftover marker on each row', async () => {
    installFakeBillsApi([
      makeBill({ id: 1, name: 'Rent', amountCents: 123456, dueDay: 28, half: 'second' }),
      makeBill({
        id: 2,
        name: 'Car insurance',
        amountCents: 0,
        kind: 'annual',
        dueMonth: 3,
        dueDay: 15,
        half: 'second',
        payLink: 'https://insurer.example.com/pay',
        countsTowardLeftover: false,
      }),
    ])
    renderRoute('/bills')

    const [insurance, rent] = within(await screen.findByRole('region', { name: 'Second half' })).getAllByRole(
      'listitem',
    )
    expect(rent).toHaveTextContent('Rent')
    expect(rent).toHaveTextContent('$1,234.56')
    expect(rent).toHaveTextContent('Due 28th')
    expect(within(rent).queryByRole('link', { name: /^Pay / })).not.toBeInTheDocument()
    expect(within(rent).queryByText('Not in leftover')).not.toBeInTheDocument()

    expect(insurance).toHaveTextContent('Car insurance')
    expect(insurance).toHaveTextContent('$0.00')
    expect(insurance).toHaveTextContent('Due Mar 15')
    expect(within(insurance).getByText('Not in leftover')).toBeVisible()
    const link = within(insurance).getByRole('link', { name: /Pay Car insurance/ })
    expect(link).toHaveAttribute('href', 'https://insurer.example.com/pay')
    expect(link).toHaveAttribute('target', '_blank')
    expect(link).toHaveAttribute('rel', 'noopener noreferrer')
    expect(link).toHaveTextContent('insurer.example.com')
  })

  it('shows an empty state whose Add bill button opens the add dialog', async () => {
    const user = userEvent.setup()
    installFakeBillsApi([])
    renderRoute('/bills')

    expect(await screen.findByText('No bills yet.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Add bill' }))
    expect(await screen.findByRole('dialog', { name: 'Add bill' })).toBeInTheDocument()
  })

  it('shows a loading state, then an error with Try again if the list fails', async () => {
    const api = installFakeBillsApi([])
    const realFetch = globalThis.fetch
    let fail = true
    globalThis.fetch = ((...args: Parameters<typeof fetch>) =>
      fail
        ? Promise.resolve(new Response(JSON.stringify({ error: 'database unavailable' }), { status: 503 }))
        : realFetch(...args)) as typeof fetch
    renderRoute('/bills')

    expect(screen.getByRole('status')).toHaveTextContent('Loading bills')
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not load bills.')
    expect(alert).toHaveTextContent('database unavailable')

    fail = false
    api.bills.push({ ...makeBill({ id: 9, name: 'Rent' }) })
    await userEvent.setup().click(within(alert).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('Rent')).toBeInTheDocument()
  })

  it('archives a bill: calls the API and the row disappears', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([
      makeBill({ id: 1, name: 'Rent', dueDay: 1 }),
      makeBill({ id: 2, name: 'Gym', dueDay: 3 }),
    ])
    renderRoute('/bills')

    await user.click(await screen.findByRole('button', { name: 'Archive Gym' }))

    await waitFor(() => expect(screen.queryByText('Gym')).not.toBeInTheDocument())
    expect(api.mutations).toEqual([{ method: 'POST', url: '/api/bills/2/archive', body: undefined }])
    expect(screen.getByText('Rent')).toBeInTheDocument()
  })

  it('Show archived lists archived bills muted with a badge, and Unarchive restores them', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([
      makeBill({ id: 1, name: 'Rent', dueDay: 1 }),
      makeBill({ id: 2, name: 'Old gym', dueDay: 3, active: false }),
    ])
    renderRoute('/bills')

    await screen.findByText('Rent')
    expect(screen.queryByText('Old gym')).not.toBeInTheDocument()

    const toggle = screen.getByRole('switch', { name: 'Show archived' })
    expect(toggle).not.toBeChecked()
    await user.click(toggle)

    const name = await screen.findByText('Old gym')
    const row = name.closest('li')!
    expect(row).toHaveAttribute('data-archived', 'true')
    expect(row).toHaveClass('text-muted-foreground')
    expect(within(row).getByText('Archived')).toBeInTheDocument()
    expect(within(row).queryByRole('button', { name: /^Archive/ })).not.toBeInTheDocument()
    const rentRow = screen.getByText('Rent').closest('li')!
    expect(rentRow).not.toHaveAttribute('data-archived')
    expect(within(rentRow).queryByText('Archived')).not.toBeInTheDocument()
    expect(api.requests.at(-1)?.url).toBe('/api/bills?includeArchived=true')

    await user.click(within(row).getByRole('button', { name: 'Unarchive Old gym' }))
    await waitFor(() =>
      expect(within(screen.getByText('Old gym').closest('li')!).queryByText('Archived')).not.toBeInTheDocument(),
    )
    expect(api.mutations).toEqual([{ method: 'POST', url: '/api/bills/2/unarchive', body: undefined }])

    await user.click(toggle)
    await waitFor(() => expect(toggle).not.toBeChecked())
    expect(await screen.findByText('Old gym')).toBeInTheDocument()
  })

  it('Edit opens the dialog prefilled and saving PUTs the bill', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([
      makeBill({
        id: 4,
        name: 'Car insurance',
        amountCents: 90000,
        kind: 'annual',
        dueMonth: 3,
        dueDay: 15,
        half: 'second',
        payLink: 'https://insurer.example.com',
        countsTowardLeftover: false,
      }),
    ])
    renderRoute('/bills')

    await user.click(await screen.findByRole('button', { name: 'Edit Car insurance' }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit bill' })
    expect(within(dialog).getByLabelText('Name')).toHaveValue('Car insurance')
    expect(within(dialog).getByLabelText('Amount ($)')).toHaveValue('900.00')
    expect(within(dialog).getByRole('combobox', { name: 'Kind' })).toHaveTextContent('Annual')
    expect(within(dialog).getByRole('combobox', { name: 'Due month' })).toHaveTextContent('March')
    expect(within(dialog).getByLabelText('Due day')).toHaveValue('15')
    expect(within(dialog).getByRole('combobox', { name: 'Half' })).toHaveTextContent('Second')
    expect(within(dialog).getByLabelText('Pay link (optional)')).toHaveValue('https://insurer.example.com')
    expect(within(dialog).getByRole('checkbox', { name: 'Counts toward leftover' })).not.toBeChecked()

    const amount = within(dialog).getByLabelText('Amount ($)')
    await user.clear(amount)
    await user.type(amount, '950.50')
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(api.mutations).toEqual([
      {
        method: 'PUT',
        url: '/api/bills/4',
        body: {
          name: 'Car insurance',
          amountCents: 95050,
          kind: 'annual',
          dueDay: 15,
          dueMonth: 3,
          half: 'second',
          payLink: 'https://insurer.example.com',
          countsTowardLeftover: false,
          remainingBalanceCents: null,
          endDate: null,
        },
      },
    ])
    expect(await screen.findByText('$950.50')).toBeInTheDocument()
  })

  it('each bill row, archived ones too, links to its history', async () => {
    installFakeBillsApi([
      makeBill({ id: 7, name: 'Internet', dueDay: 20, half: 'second' }),
      makeBill({ id: 8, name: 'Old gym', active: false }),
    ])
    renderRoute('/bills')

    const link = await screen.findByRole('link', { name: 'History of Internet' })
    expect(link).toHaveAttribute('href', '/bills/7/history')
    expect(link).toHaveTextContent('History')
    expect(screen.queryByRole('link', { name: 'History of Old gym' })).not.toBeInTheDocument()

    await userEvent.setup().click(screen.getByRole('switch', { name: 'Show archived' }))
    expect(await screen.findByRole('link', { name: 'History of Old gym' })).toHaveAttribute('href', '/bills/8/history')
  })

  it('shows an installment bill with its badge, balance and end date', async () => {
    installFakeBillsApi([
      makeBill({
        id: 1,
        name: 'Car loan',
        amountCents: 12000,
        kind: 'installment',
        dueDay: 10,
        remainingBalanceCents: 420000,
        endDate: '2027-03-10',
      }),
      makeBill({ id: 2, name: 'Rent', amountCents: 150000, dueDay: 1 }),
    ])
    renderRoute('/bills')

    const loan = within((await screen.findByText('Car loan')).closest('li')!)
    expect(loan.getByText('Installment')).toBeInTheDocument()
    expect(loan.getByText('Balance $4,200.00 · Ends Mar 10, 2027')).toBeInTheDocument()
    expect(loan.getByText('Due 10th')).toBeInTheDocument()

    const rent = within(screen.getByText('Rent').closest('li')!)
    expect(rent.queryByText('Installment')).not.toBeInTheDocument()
    expect(rent.queryByText(/^Balance/)).not.toBeInTheDocument()
  })

  it('shows a paid-off loan as Balance $0.00', async () => {
    installFakeBillsApi([
      makeBill({ id: 1, name: 'Card', kind: 'installment', remainingBalanceCents: 0, endDate: '2026-12-31' }),
    ])
    renderRoute('/bills')
    expect(await screen.findByText('Balance $0.00 · Ends Dec 31, 2026')).toBeInTheDocument()
  })

  it('on mobile the details take the full row, with the amount and actions wrapping below', async () => {
    installFakeBillsApi([
      makeBill({ id: 1, name: 'Car loan', kind: 'installment', remainingBalanceCents: 420000, endDate: '2027-03-10' }),
    ])
    renderRoute('/bills')
    const li = (await screen.findByText('Car loan')).closest('li')!
    expect(li.querySelector('[data-slot="details"]')).toHaveClass('basis-full', 'sm:basis-0', 'sm:flex-1')
    expect(li.querySelector('[data-slot="actions"]')).toHaveClass('ml-auto', 'sm:ml-0')
  })
})
