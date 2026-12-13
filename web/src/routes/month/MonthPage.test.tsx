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

  it('lists lines with ordinal due day, amount, Pay link or dash, and a status control', async () => {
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
    const due = within(rentRow).getByRole('button', { name: 'Mark Rent submitted' })
    expect(due).toHaveTextContent('Due')
    expect(due).toHaveClass('bg-status-due')
    expect(due).not.toHaveClass('bg-primary')

    const second = section('Second half')
    const phoneRow = second.getByText('Phone').closest('li')!
    expect(phoneRow).toHaveTextContent('20th')
    expect(phoneRow).toHaveTextContent('$45.99')
    expect(within(phoneRow).getByText('–')).toBeInTheDocument()
    expect(within(phoneRow).queryByRole('link')).not.toBeInTheDocument()
    expect(within(phoneRow).getByRole('button', { name: 'Mark Phone paid' })).toHaveClass('bg-status-submitted')
    const waterRow = second.getByText('Water').closest('li')!
    const paid = within(waterRow).getByText('Paid')
    expect(paid).toHaveClass('bg-status-paid')
    expect(paid.tagName).toBe('SPAN')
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

describe('MonthPage pay run', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date(2026, 11, 12, 9, 30))
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  function row(name: string) {
    return within(screen.getByText(name).closest('li')!)
  }

  it('one click advances due to submitted to paid; a paid line cannot advance', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    await user.click(row('Rent').getByRole('button', { name: 'Mark Rent submitted' }))
    const submitted = await row('Rent').findByRole('button', { name: 'Mark Rent paid' })
    expect(submitted).toHaveTextContent('Submitted')
    expect(submitted).toHaveClass('bg-status-submitted')

    await user.click(submitted)
    const paid = await row('Rent').findByText('Paid')
    expect(paid).toHaveClass('bg-status-paid')
    expect(row('Rent').queryByRole('button', { name: /^Mark Rent/ })).not.toBeInTheDocument()

    expect(api.mutations).toEqual([
      { method: 'PATCH', url: '/api/months/2026-12/lines/1', body: { status: 'submitted' } },
      { method: 'PATCH', url: '/api/months/2026-12/lines/1', body: { status: 'paid' } },
    ])
    expect(api.months['2026-12'].lines[0].status).toBe('paid')
  })

  it('Step back moves a submitted or paid line back one step; due lines have none', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent, phone, water] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    expect(row('Rent').queryByRole('button', { name: /Step Rent back/ })).not.toBeInTheDocument()

    await user.click(row('Water').getByRole('button', { name: 'Step Water back to submitted' }))
    expect(await row('Water').findByRole('button', { name: 'Mark Water paid' })).toHaveClass('bg-status-submitted')
    expect(row('Water').getByRole('button', { name: 'Step Water back to due' })).toBeInTheDocument()

    await user.click(row('Phone').getByRole('button', { name: 'Step Phone back to due' }))
    expect(await row('Phone').findByRole('button', { name: 'Mark Phone submitted' })).toHaveClass('bg-status-due')
    expect(row('Phone').queryByRole('button', { name: /Step Phone back/ })).not.toBeInTheDocument()

    expect(api.mutations).toEqual([
      { method: 'PATCH', url: '/api/months/2026-12/lines/4', body: { status: 'submitted' } },
      { method: 'PATCH', url: '/api/months/2026-12/lines/3', body: { status: 'due' } },
    ])
  })

  it('shows a status change at once, before the API answers', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent, savings] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')
    expect(screen.getByTestId('First half progress')).toHaveTextContent('0 of 2 paid, 0 submitted')

    const hold = api.holdNext()
    await user.click(row('Rent').getByRole('button', { name: 'Mark Rent submitted' }))

    const optimistic = row('Rent').getByRole('button', { name: 'Mark Rent paid' })
    expect(optimistic).toHaveClass('bg-status-submitted')
    expect(screen.getByTestId('First half progress')).toHaveTextContent('0 of 2 paid, 1 submitted')
    expect(api.mutations).toEqual([{ method: 'PATCH', url: '/api/months/2026-12/lines/1', body: { status: 'submitted' } }])
    expect(api.months['2026-12'].lines[0].status).toBe('due')

    hold.release()
    await waitFor(() => expect(api.months['2026-12'].lines[0].status).toBe('submitted'))
    expect(row('Rent').getByRole('button', { name: 'Mark Rent paid' })).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('rolls a refused status change back and names the line in an alert', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent, savings] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    const hold = api.holdNext()
    api.nextError = { status: 400, body: { error: 'status: should be either due, submitted or paid' } }
    await user.click(row('Rent').getByRole('button', { name: 'Mark Rent submitted' }))
    expect(row('Rent').getByRole('button', { name: 'Mark Rent paid' })).toBeInTheDocument()

    hold.release()
    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not update Rent: status: should be either due, submitted or paid')
    expect(row('Rent').getByRole('alert')).toBe(alert)
    const back = row('Rent').getByRole('button', { name: 'Mark Rent submitted' })
    expect(back).toHaveClass('bg-status-due')
    expect(screen.getByTestId('First half progress')).toHaveTextContent('0 of 2 paid, 0 submitted')
  })

  it('rolls back when the API cannot be reached, and keeps showing the month', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent, phone] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    api.unreachable = true
    await user.click(row('Phone').getByRole('button', { name: 'Mark Phone paid' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Could not update Phone: Cannot reach the API')
    expect(row('Phone').getByRole('button', { name: 'Mark Phone paid' })).toHaveClass('bg-status-submitted')
    expect(screen.getByText('Rent')).toBeInTheDocument()
    expect(screen.queryByText('Could not load the budget month.')).not.toBeInTheDocument()
  })

  it('edits a line amount for this month and shows the API totals', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent, savings, phone], income: [pay30, pay15] } })
    const user = userEvent.setup()
    renderRoute('/')
    const first = await findSection('First half')
    expect(screen.getByTestId('First half header leftover')).toHaveTextContent('$500.00')

    await user.click(row('Rent').getByRole('button', { name: 'Edit amount for Rent' }))
    const form = within(first.getByRole('form', { name: 'Edit amount for Rent' }))
    const input = form.getByLabelText('Amount this month')
    expect(input).toHaveValue('1500.00')
    expect(input).toHaveFocus()

    await user.clear(input)
    await user.type(input, '1,612.34{Enter}')

    await waitFor(() => expect(first.queryByRole('form')).not.toBeInTheDocument())
    expect(api.mutations).toEqual([
      { method: 'PATCH', url: '/api/months/2026-12/lines/1', body: { amountCents: 161234 } },
    ])
    expect(row('Rent').getByText('$1,612.34')).toBeInTheDocument()
    const totals = within(first.getByRole('group', { name: 'First half totals' }))
    expect(totals.getByText('Bills total').nextSibling).toHaveTextContent('$1,812.34')
    expect(totals.getByText('Counted total').nextSibling).toHaveTextContent('$1,612.34')
    expect(screen.getByTestId('First half totals leftover')).toHaveTextContent('$387.66')
    expect(screen.getByTestId('First half header leftover')).toHaveTextContent('$387.66')
    const month = within(screen.getByRole('group', { name: 'Month totals' }))
    expect(month.getByText('Bills total').nextSibling).toHaveTextContent('$1,858.33')
    expect(screen.getByTestId('Month totals leftover')).toHaveTextContent('$351.67')
  })

  it('clicking the amount opens the editor; Save sends it', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [phone] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Phone')

    await user.click(row('Phone').getByText('$45.99'))
    const form = within(screen.getByRole('form', { name: 'Edit amount for Phone' }))
    await user.clear(form.getByLabelText('Amount this month'))
    await user.type(form.getByLabelText('Amount this month'), '52')
    await user.click(form.getByRole('button', { name: 'Save' }))

    expect(await row('Phone').findByText('$52.00')).toBeInTheDocument()
    expect(api.mutations).toEqual([{ method: 'PATCH', url: '/api/months/2026-12/lines/3', body: { amountCents: 5200 } }])
  })

  it('Escape or Cancel closes the amount editor without a request', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    await user.click(row('Rent').getByRole('button', { name: 'Edit amount for Rent' }))
    await user.type(screen.getByLabelText('Amount this month'), '9')
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('form')).not.toBeInTheDocument()

    await user.click(row('Rent').getByRole('button', { name: 'Edit amount for Rent' }))
    await user.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(screen.queryByRole('form')).not.toBeInTheDocument()

    expect(row('Rent').getByText('$1,500.00')).toBeInTheDocument()
    expect(api.mutations).toEqual([])
  })

  it('an invalid amount shows an inline error and sends nothing', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    await user.click(row('Rent').getByRole('button', { name: 'Edit amount for Rent' }))
    const form = within(screen.getByRole('form', { name: 'Edit amount for Rent' }))
    const input = form.getByLabelText('Amount this month')
    for (const bad of ['12.345', '-5', 'abc', '']) {
      await user.clear(input)
      if (bad) await user.type(input, bad)
      await user.click(form.getByRole('button', { name: 'Save' }))
      expect(form.getByText('Enter an amount like 1234.56')).toBeInTheDocument()
      expect(input).toHaveAttribute('aria-invalid', 'true')
    }
    await user.type(input, '{Enter}')
    expect(api.mutations).toEqual([])
    expect(screen.getByRole('form')).toBeInTheDocument()
  })

  it('a failed amount save keeps the old amount and shows an alert', async () => {
    const api = installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    await user.click(row('Rent').getByRole('button', { name: 'Edit amount for Rent' }))
    await user.clear(screen.getByLabelText('Amount this month'))
    await user.type(screen.getByLabelText('Amount this month'), '10')
    api.nextError = { status: 500, body: { error: 'internal error' } }
    await user.click(screen.getByRole('button', { name: 'Save' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not save the amount for Rent: internal error')
    expect(row('Rent').getByText('$1,500.00')).toBeInTheDocument()
    expect(screen.getByRole('form', { name: 'Edit amount for Rent' })).toBeInTheDocument()
    expect(api.months['2026-12'].lines[0].amountCents).toBe(150000)
  })

  it('each half header shows its progress (every line counts) and its leftover', async () => {
    const paidSavings = { ...savings, status: 'paid' as const }
    installFakeMonthsApi({ '2026-12': { lines: [rent, paidSavings, phone, water], income: [pay30, pay15] } })
    renderRoute('/')
    await screen.findByText('Rent')

    expect(screen.getByTestId('First half progress')).toHaveTextContent('1 of 2 paid, 0 submitted')
    expect(screen.getByTestId('Second half progress')).toHaveTextContent('1 of 2 paid, 1 submitted')
    expect(screen.getByTestId('First half header leftover')).toHaveTextContent('$500.00')
    const second = screen.getByTestId('Second half header leftover')
    expect(second).toHaveTextContent('-$65.99')
    expect(second).toHaveClass('text-destructive')
    expect(screen.getByTestId('First half header leftover')).not.toHaveClass('text-destructive')
  })

  it('a half with no lines shows no progress text', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    renderRoute('/')
    await screen.findByText('Rent')
    expect(screen.queryByTestId('Second half progress')).not.toBeInTheDocument()
    expect(screen.getByTestId('Second half header leftover')).toHaveTextContent('$0.00')
  })

  it.each([
    [10, 'First half', 'Second half', 'first-half'],
    [15, 'First half', 'Second half', 'first-half'],
    [16, 'Second half', 'First half', 'second-half'],
    [20, 'Second half', 'First half', 'second-half'],
    [31, 'Second half', 'First half', 'second-half'],
  ])('on day %i the %s is the current pay run', async (day, currentName, otherName, id) => {
    vi.setSystemTime(new Date(2026, 11, day, 9, 30))
    installFakeMonthsApi({ '2026-12': { lines: [rent, phone] } })
    const user = userEvent.setup()
    renderRoute('/')
    await screen.findByText('Rent')

    const current = screen.getByRole('region', { name: currentName })
    expect(current).toHaveAttribute('data-current', 'true')
    expect(current).toHaveClass('border-l-4', 'border-primary')
    expect(within(current).getByText('Current pay run')).toBeInTheDocument()
    const other = screen.getByRole('region', { name: otherName })
    expect(other).not.toHaveAttribute('data-current')
    expect(within(other).queryByText('Current pay run')).not.toBeInTheDocument()

    const link = screen.getByRole('link', { name: 'Go to current pay run' })
    expect(link).toHaveAttribute('href', `#${id}`)
    expect(current).toHaveAttribute('id', id)
    await user.click(link)
    expect(current).toHaveFocus()
  })

  it('the current month opened by its URL is highlighted too', async () => {
    vi.setSystemTime(new Date(2026, 11, 20, 9, 30))
    installFakeMonthsApi({ '2026-12': { lines: [rent] } })
    renderRoute('/months/2026-12')
    await screen.findByText('Rent')
    expect(screen.getByRole('region', { name: 'Second half' })).toHaveAttribute('data-current', 'true')
    expect(screen.getByRole('link', { name: 'Go to current pay run' })).toBeInTheDocument()
  })

  it('another month highlights neither half and shows no link', async () => {
    installFakeMonthsApi({ '2026-11': { lines: [rent, phone] }, '2027-01': { lines: [rent] } })
    const user = userEvent.setup()
    renderRoute('/months/2026-11')
    await screen.findByText('Rent')
    expect(document.querySelector('[data-current]')).toBeNull()
    expect(screen.queryByText('Current pay run')).not.toBeInTheDocument()
    expect(screen.queryByRole('link', { name: 'Go to current pay run' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('link', { name: 'Next month (December 2026)' }))
    await user.click(screen.getByRole('link', { name: 'Next month (January 2027)' }))
    await screen.findByText('Rent')
    expect(document.querySelector('[data-current]')).toBeNull()
  })

  it('a current month that is not created yet shows no link', async () => {
    installFakeMonthsApi()
    renderRoute('/')
    await screen.findByText('No budget month for December 2026 yet.')
    expect(screen.queryByRole('link', { name: 'Go to current pay run' })).not.toBeInTheDocument()
  })

  it('the Pay link still opens in a new tab; no pay link shows a dash', async () => {
    installFakeMonthsApi({ '2026-12': { lines: [rent, savings] } })
    renderRoute('/')
    await screen.findByText('Rent')
    const pay = row('Rent').getByRole('link', { name: 'Pay Rent (opens in a new tab)' })
    expect(pay).toHaveAttribute('target', '_blank')
    expect(pay).toHaveAttribute('rel', 'noopener noreferrer')
    expect(row('Savings').getByText('–')).toBeInTheDocument()
  })
})
