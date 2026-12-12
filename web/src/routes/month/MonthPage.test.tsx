import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { IncomeEntry } from '@/api/months'
import { installFakeMonthsApi, makeLine } from '@/test/fakeMonthsApi'
import { renderRoute } from '@/test/render'

const rent = makeLine({ id: 1, name: 'Rent', amountCents: 150000, dueDay: 1, payLink: 'https://landlord.example.com' })
const savings = makeLine({ id: 2, name: 'Savings', amountCents: 20000, dueDay: 5, countsTowardLeftover: false })
const phone = makeLine({ id: 3, name: 'Phone', amountCents: 4599, dueDay: 20, half: 'second', status: 'submitted' })
const water = makeLine({ id: 4, name: 'Water', amountCents: 3000, dueDay: 28, half: 'second', status: 'paid' })
const pay30: IncomeEntry = { id: 10, half: 'first', amountCents: 200000, label: 'Paycheck 30th' }
const pay15: IncomeEntry = { id: 11, half: 'second', amountCents: 1000, label: null }

function section(name: RegExp | string) {
  return within(screen.getByRole('region', { name }))
}

async function findSection(name: string) {
  return within(await screen.findByRole('region', { name }))
}

describe('MonthPage', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 12, 9, 30))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('/ shows the current month from the local date', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    renderRoute('/')
    expect(screen.getByRole('heading', { level: 1, name: 'December 2026' })).toBeInTheDocument()
    expect(await screen.findByText('Rent')).toBeInTheDocument()
    expect(api.requests[0]).toMatchObject({ method: 'GET', url: '/api/months/2026-12' })
  })

  it('/months/:ym shows that month; a malformed :ym shows the not-found page', async () => {
    installFakeMonthsApi()
    renderRoute('/months/2027-03')
    expect(screen.getByRole('heading', { level: 1, name: 'March 2027' })).toBeInTheDocument()
    expect(await screen.findByText('No budget month for March 2027 yet.')).toBeInTheDocument()
  })

  it.each(['2026-13', '2026-1', '26-01', 'abc'])('a malformed month %s is not found', (bad) => {
    installFakeMonthsApi()
    renderRoute(`/months/${bad}`)
    expect(screen.getByText('Page not found.')).toBeInTheDocument()
  })

  it('previous and next links wrap across the year boundary', async () => {
    installFakeMonthsApi({ '2027-01': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/months/2026-12')

    const next = screen.getByRole('link', { name: 'Next month (January 2027)' })
    expect(next).toHaveAttribute('href', '/months/2027-01')
    expect(screen.getByRole('link', { name: 'Previous month (November 2026)' })).toHaveAttribute('href', '/months/2026-11')

    await user.click(next)
    expect(screen.getByRole('heading', { level: 1, name: 'January 2027' })).toBeInTheDocument()
    expect(await screen.findByText('Rent')).toBeInTheDocument()

    await user.click(screen.getByRole('link', { name: 'Previous month (December 2026)' }))
    expect(screen.getByRole('heading', { level: 1, name: 'December 2026' })).toBeInTheDocument()
  })

  it('January goes back to December of the previous year', () => {
    installFakeMonthsApi()
    renderRoute('/months/2026-01')
    expect(screen.getByRole('link', { name: 'Previous month (December 2025)' })).toHaveAttribute('href', '/months/2025-12')
  })

  it('an absent month offers Create this month, which POSTs and shows it', async () => {
    const api = installFakeMonthsApi({}, [rent, phone])
    const user = userEvent.setup()
    renderRoute('/')

    expect(await screen.findByText('No budget month for December 2026 yet.')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Create this month' }))

    expect(await screen.findByText('Rent')).toBeInTheDocument()
    expect(screen.getByText('Phone')).toBeInTheDocument()
    expect(screen.queryByText(/No budget month/)).not.toBeInTheDocument()
    expect(api.mutations).toEqual([{ method: 'POST', url: '/api/months', body: { month: '2026-12' } }])
  })

  it('a 409 on create refetches and shows the month', async () => {
    const api = installFakeMonthsApi({}, [])
    const user = userEvent.setup()
    renderRoute('/')

    await screen.findByText('No budget month for December 2026 yet.')
    // Someone else created it meanwhile.
    api.months['2026-12'] = { lines: [{ ...rent }], income: [] }
    await user.click(screen.getByRole('button', { name: 'Create this month' }))

    expect(await screen.findByText('Rent')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(api.requests.filter((r) => r.method === 'GET' && r.url === '/api/months/2026-12')).toHaveLength(2)
  })

  it('a failed create shows an error alert with retry', async () => {
    const api = installFakeMonthsApi({}, [rent])
    const user = userEvent.setup()
    renderRoute('/')

    await screen.findByText('No budget month for December 2026 yet.')
    api.unreachable = true
    await user.click(screen.getByRole('button', { name: 'Create this month' }))
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not create the budget month.')

    api.unreachable = false
    await user.click(within(alert).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('Rent')).toBeInTheDocument()
  })

  it('an unreachable API shows an error alert with retry', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    api.unreachable = true
    const user = userEvent.setup()
    renderRoute('/')

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not load the budget month.')
    expect(alert).toHaveTextContent('Check that the API is running.')

    api.unreachable = false
    await user.click(within(alert).getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('Rent')).toBeInTheDocument()
  })

  it('shows the first half, then the second half, then the month totals', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, phone] } })
    renderRoute('/')
    await screen.findByText('Rent')
    const headings = screen.getAllByRole('heading', { level: 2 }).map((h) => h.textContent)
    expect(headings).toEqual(['First half', 'Second half', 'Month totals'])
  })

  it('lists lines with ordinal due day, amount, Pay link or dash, and a status badge', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, phone, water] } })
    renderRoute('/')
    const first = await findSection('First half')

    const rentRow = first.getByText('Rent').closest('li')!
    expect(rentRow).toHaveTextContent('1st')
    expect(rentRow).toHaveTextContent('$1,500.00')
    const pay = within(rentRow).getByRole('link', { name: 'Pay Rent (opens in a new tab)' })
    expect(pay).toHaveTextContent('Pay')
    expect(pay).toHaveAttribute('href', 'https://landlord.example.com')
    expect(pay).toHaveAttribute('target', '_blank')
    expect(pay).toHaveAttribute('rel', 'noopener noreferrer')
    const due = within(rentRow).getByText('Due')
    expect(due).toHaveClass('bg-status-due')
    expect(due.tagName).toBe('SPAN')

    const second = section('Second half')
    const phoneRow = second.getByText('Phone').closest('li')!
    expect(phoneRow).toHaveTextContent('20th')
    expect(phoneRow).toHaveTextContent('$45.99')
    expect(within(phoneRow).getByText('–')).toBeInTheDocument()
    expect(within(phoneRow).queryByRole('link')).not.toBeInTheDocument()
    expect(within(phoneRow).getByText('Submitted')).toHaveClass('bg-status-submitted')
    expect(within(second.getByText('Water').closest('li')!).getByText('Paid')).toHaveClass('bg-status-paid')

    // Statuses are not changeable yet.
    expect(within(rentRow).queryByRole('button')).not.toBeInTheDocument()
  })

  it('a half with no lines says so', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    renderRoute('/')
    const second = await findSection('Second half')
    expect(second.getByText('No bills in this half.')).toBeInTheDocument()
  })

  it('marks lines that do not count toward leftover and excludes them from the counted total', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, savings] } })
    renderRoute('/')
    const first = await findSection('First half')
    const row = first.getByText('Savings').closest('li')!
    expect(within(row).getByText('Not counted')).toBeInTheDocument()
    expect(row).toHaveClass('text-muted-foreground')
    expect(within(first.getByText('Rent').closest('li')!).queryByText('Not counted')).not.toBeInTheDocument()

    const totals = within(first.getByRole('group', { name: 'First half totals' }))
    expect(totals.getByText('Bills total').nextSibling).toHaveTextContent('$1,700.00')
    expect(totals.getByText('Counted total').nextSibling).toHaveTextContent('$1,500.00')
  })

  it('shows each half’s totals with the leftover prominent, negative in the destructive colour', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, savings, phone], income: [pay30, pay15] } })
    renderRoute('/')
    await screen.findByText('Rent')

    const firstTotals = within(screen.getByRole('group', { name: 'First half totals' }))
    expect(firstTotals.getByText('Income total').nextSibling).toHaveTextContent('$2,000.00')
    const firstLeftover = screen.getByTestId('First half totals leftover')
    expect(firstLeftover).toHaveTextContent('$500.00')
    expect(firstLeftover).toHaveClass('text-2xl')
    expect(firstLeftover).not.toHaveClass('text-destructive')

    const secondLeftover = screen.getByTestId('Second half totals leftover')
    expect(secondLeftover).toHaveTextContent('-$35.99')
    expect(secondLeftover).toHaveClass('text-destructive')

    const month = within(screen.getByRole('group', { name: 'Month totals' }))
    expect(month.getByText('Bills total').nextSibling).toHaveTextContent('$1,745.99')
    expect(month.getByText('Counted total').nextSibling).toHaveTextContent('$1,545.99')
    expect(month.getByText('Income total').nextSibling).toHaveTextContent('$2,010.00')
    expect(screen.getByTestId('Month totals leftover')).toHaveTextContent('$464.01')
  })

  it('lists income entries with their label, or "Income" when there is none', async () => {
    installFakeMonthsApi({ '2026-12': { income: [pay30, pay15] } })
    renderRoute('/')
    const first = await findSection('First half')
    expect(first.getByText('Paycheck 30th').closest('li')).toHaveTextContent('$2,000.00')
    const secondIncome = within(section('Second half').getByRole('list', { name: 'Second half income' }))
    expect(secondIncome.getByText('Income').closest('li')).toHaveTextContent('$10.00')
  })

  it('adds income inline and refetches the totals', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [phone] } })
    const user = userEvent.setup()
    renderRoute('/')
    const second = await findSection('Second half')

    await user.click(second.getByRole('button', { name: 'Add income to the second half' }))
    const form = within(second.getByRole('form', { name: 'New income' }))
    const save = form.getByRole('button', { name: 'Save' })
    expect(save).toBeDisabled()

    await user.type(form.getByLabelText('Amount'), '1,234.5')
    await user.type(form.getByLabelText('Label'), '  Paycheck 15th ')
    await user.click(save)

    expect(await second.findByText('Paycheck 15th')).toBeInTheDocument()
    expect(second.queryByRole('form')).not.toBeInTheDocument()
    expect(api.mutations).toEqual([
      { method: 'POST', url: '/api/months/2026-12/income', body: { half: 'second', amountCents: 123450, label: 'Paycheck 15th' } },
    ])
    await waitFor(() => expect(screen.getByTestId('Second half totals leftover')).toHaveTextContent('$1,188.51'))
  })

  it('edits income inline; an invalid amount shows an error and disables Save', async () => {
    const api = installFakeMonthsApi({ '2026-12': { income: [pay30] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')

    await user.click(first.getByRole('button', { name: 'Edit income Paycheck 30th' }))
    const form = within(first.getByRole('form', { name: 'Edit income Paycheck 30th' }))
    const amount = form.getByLabelText('Amount')
    expect(amount).toHaveValue('2000.00')
    expect(form.getByLabelText('Label')).toHaveValue('Paycheck 30th')

    await user.clear(amount)
    await user.type(amount, '12.345')
    expect(form.getByText('Enter an amount like 1234.56')).toBeInTheDocument()
    expect(amount).toHaveAttribute('aria-invalid', 'true')
    expect(form.getByRole('button', { name: 'Save' })).toBeDisabled()

    await user.clear(amount)
    await user.type(amount, '2100')
    expect(form.queryByText('Enter an amount like 1234.56')).not.toBeInTheDocument()
    await user.clear(form.getByLabelText('Label'))
    await user.click(form.getByRole('button', { name: 'Save' }))

    const income = within(first.getByRole('list', { name: 'First half income' }))
    expect(await income.findByText('Income')).toBeInTheDocument()
    expect(income.getByText('Income').closest('li')).toHaveTextContent('$2,100.00')
    expect(api.mutations).toEqual([
      { method: 'PUT', url: '/api/months/2026-12/income/10', body: { amountCents: 210000, label: null } },
    ])
    await waitFor(() => expect(screen.getByTestId('First half totals leftover')).toHaveTextContent('$2,100.00'))
  })

  it('Cancel closes the inline form without saving', async () => {
    const api = installFakeMonthsApi({ '2026-12': { income: [pay30] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')
    await user.click(first.getByRole('button', { name: 'Edit income Paycheck 30th' }))
    await user.click(first.getByRole('button', { name: 'Cancel' }))
    expect(first.queryByRole('form')).not.toBeInTheDocument()
    expect(api.mutations).toEqual([])
  })

  it('Escape closes the inline form without saving', async () => {
    const api = installFakeMonthsApi({ '2026-12': { income: [pay30] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')
    await user.click(first.getByRole('button', { name: 'Add income to the first half' }))
    await user.type(first.getByLabelText('Amount'), '12')
    await user.keyboard('{Escape}')
    expect(first.queryByRole('form')).not.toBeInTheDocument()
    expect(api.mutations).toEqual([])
  })

  it('places every line cell in a fixed grid slot so badges line up on mobile', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, savings] } })
    renderRoute('/')
    const first = await findSection('First half')
    for (const name of ['Rent', 'Savings']) {
      const row = first.getByText(name).closest('li')!
      const badgeSlot = row.querySelector('[data-slot="status"]')!
      expect(badgeSlot).toHaveClass('col-start-3', 'row-start-2', 'justify-self-end', 'sm:col-start-5', 'sm:row-start-1')
    }
  })

  it('shows a save error inline', async () => {
    const api = installFakeMonthsApi({ '2026-12': { income: [pay30] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')
    await user.click(first.getByRole('button', { name: 'Edit income Paycheck 30th' }))
    api.nextError = { status: 400, body: { error: 'amountCents: should be at least 0' } }
    await user.click(first.getByRole('button', { name: 'Save' }))
    expect(await first.findByRole('alert')).toHaveTextContent('amountCents: should be at least 0')
    expect(first.getByRole('form')).toBeInTheDocument()
  })

  it('removes income and refetches the totals', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent], income: [pay30] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')
    expect(screen.getByTestId('First half totals leftover')).toHaveTextContent('$500.00')

    await user.click(first.getByRole('button', { name: 'Remove income Paycheck 30th' }))

    await waitFor(() => expect(first.queryByText('Paycheck 30th')).not.toBeInTheDocument())
    expect(first.getByText('No income in this half yet.')).toBeInTheDocument()
    expect(api.mutations).toEqual([{ method: 'DELETE', url: '/api/months/2026-12/income/10', body: undefined }])
    expect(screen.getByTestId('First half totals leftover')).toHaveTextContent('-$1,500.00')
    expect(screen.getByTestId('First half totals leftover')).toHaveClass('text-destructive')
  })
})
