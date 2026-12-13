import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent, { type UserEvent } from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { installFakeBillsApi, makeBill } from '@/test/fakeBillsApi'
import { renderRoute } from '@/test/render'

async function openAddDialog(user: UserEvent) {
  await user.click(await screen.findByRole('button', { name: 'Add bill' }))
  return screen.findByRole('dialog', { name: 'Add bill' })
}

async function choose(user: UserEvent, dialog: HTMLElement, label: string, option: string) {
  await user.click(within(dialog).getByRole('combobox', { name: label }))
  await user.click(await screen.findByRole('option', { name: option }))
}

function field(dialog: HTMLElement, label: string) {
  return within(dialog).getByLabelText(label)
}

describe('BillDialog', () => {
  it('has the fields, with Kind offering Monthly, Annual and Installment and leftover checked', async () => {
    const user = userEvent.setup()
    installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    for (const label of ['Name', 'Amount ($)', 'Due day', 'Pay link (optional)']) {
      expect(field(dialog, label)).toBeInTheDocument()
    }
    expect(within(dialog).getByRole('combobox', { name: 'Kind' })).toHaveTextContent('Monthly')
    expect(within(dialog).getByRole('combobox', { name: 'Half' })).toBeInTheDocument()
    expect(within(dialog).getByRole('checkbox', { name: 'Counts toward leftover' })).toBeChecked()

    await user.click(within(dialog).getByRole('combobox', { name: 'Kind' }))
    const options = (await screen.findAllByRole('option')).map((o) => o.textContent)
    expect(options).toEqual(['Monthly', 'Annual', 'Installment'])
  })

  it('shows Due month only for Annual bills', async () => {
    const user = userEvent.setup()
    installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    expect(within(dialog).queryByRole('combobox', { name: 'Due month' })).not.toBeInTheDocument()
    await choose(user, dialog, 'Kind', 'Annual')
    expect(within(dialog).getByRole('combobox', { name: 'Due month' })).toBeInTheDocument()
    await choose(user, dialog, 'Kind', 'Monthly')
    expect(within(dialog).queryByRole('combobox', { name: 'Due month' })).not.toBeInTheDocument()
  })

  it('creates a bill with integer cents, closes, and the list refetches', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), '  Streaming  ')
    await user.type(field(dialog, 'Amount ($)'), '19.99')
    await user.type(field(dialog, 'Due day'), '28')
    await user.type(field(dialog, 'Pay link (optional)'), 'https://tv.example.com/billing')
    await user.click(within(dialog).getByRole('checkbox', { name: 'Counts toward leftover' }))
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(api.mutations).toEqual([
      {
        method: 'POST',
        url: '/api/bills',
        body: {
          name: 'Streaming',
          amountCents: 1999,
          kind: 'monthly',
          dueDay: 28,
          dueMonth: null,
          half: 'second',
          payLink: 'https://tv.example.com/billing',
          countsTowardLeftover: false,
          remainingBalanceCents: null,
          endDate: null,
        },
      },
    ])
    const second = await screen.findByRole('region', { name: 'Second half' })
    expect(within(second).getByText('Streaming')).toBeInTheDocument()
    expect(within(second).getByText('$19.99')).toBeInTheDocument()
    expect(within(second).getByText('Not in leftover')).toBeInTheDocument()
  })

  it('converts 0.1 dollars to 10 cents and sends an annual bill with its month', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), 'Domain')
    await user.type(field(dialog, 'Amount ($)'), '0.1')
    await choose(user, dialog, 'Kind', 'Annual')
    await choose(user, dialog, 'Due month', 'February')
    await user.type(field(dialog, 'Due day'), '29')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    await waitFor(() => expect(api.mutations).toHaveLength(1))
    expect(api.mutations[0].body).toMatchObject({
      amountCents: 10,
      kind: 'annual',
      dueMonth: 2,
      dueDay: 29,
      half: 'second',
      payLink: null,
      countsTowardLeftover: true,
    })
    expect(await screen.findByText('Due Feb 29')).toBeInTheDocument()
  })

  it('blocks submit and shows each invalid field next to it', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), '   ')
    await user.type(field(dialog, 'Amount ($)'), '-5')
    await user.type(field(dialog, 'Pay link (optional)'), 'example.com')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    expect(field(dialog, 'Name')).toHaveAccessibleDescription('Enter a name.')
    expect(field(dialog, 'Amount ($)')).toHaveAccessibleDescription(
      'Enter a dollar amount of 0 or more, with at most 2 decimal places.',
    )
    expect(field(dialog, 'Due day')).toHaveAccessibleDescription('Enter the day it is due.')
    expect(field(dialog, 'Pay link (optional)')).toHaveAccessibleDescription(
      'Enter a full web address starting with http:// or https://.',
    )
    for (const label of ['Name', 'Amount ($)', 'Due day', 'Pay link (optional)']) {
      expect(field(dialog, label)).toHaveAttribute('aria-invalid', 'true')
    }
    expect(api.mutations).toEqual([])
    expect(screen.getByRole('dialog', { name: 'Add bill' })).toBeInTheDocument()

    // fixing a field clears its message
    await user.type(field(dialog, 'Name'), 'Gym')
    expect(field(dialog, 'Name')).not.toHaveAttribute('aria-invalid')
  })

  it.each([
    ['1.234', 'Enter a dollar amount of 0 or more, with at most 2 decimal places.'],
    ['abc', 'Enter a dollar amount of 0 or more, with at most 2 decimal places.'],
    ['', 'Enter an amount.'],
  ])('rejects the amount %j', async (amount, message) => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), 'Gym')
    if (amount) await user.type(field(dialog, 'Amount ($)'), amount)
    await user.type(field(dialog, 'Due day'), '3')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    expect(field(dialog, 'Amount ($)')).toHaveAccessibleDescription(message)
    expect(api.mutations).toEqual([])
  })

  it('requires a due month for Annual and rejects a day that month lacks (Feb 30, Apr 31)', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), 'Insurance')
    await user.type(field(dialog, 'Amount ($)'), '900')
    await choose(user, dialog, 'Kind', 'Annual')
    await user.type(field(dialog, 'Due day'), '30')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
    expect(within(dialog).getByRole('combobox', { name: 'Due month' })).toHaveAccessibleDescription(
      'Choose the month it is due.',
    )

    await choose(user, dialog, 'Due month', 'February')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
    expect(field(dialog, 'Due day')).toHaveAccessibleDescription('February has no day 30.')

    await choose(user, dialog, 'Due month', 'April')
    await user.clear(field(dialog, 'Due day'))
    await user.type(field(dialog, 'Due day'), '31')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
    expect(field(dialog, 'Due day')).toHaveAccessibleDescription('April has no day 31.')

    await user.clear(field(dialog, 'Due day'))
    await user.type(field(dialog, 'Due day'), '32')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
    expect(field(dialog, 'Due day')).toHaveAccessibleDescription('Enter a day from 1 to 31.')
    expect(api.mutations).toEqual([])
  })

  it('rejects non-http(s) pay links', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)
    await user.type(field(dialog, 'Name'), 'Gym')
    await user.type(field(dialog, 'Amount ($)'), '30')
    await user.type(field(dialog, 'Due day'), '3')

    for (const link of ['ftp://x', 'javascript:alert(1)', 'example.com']) {
      await user.clear(field(dialog, 'Pay link (optional)'))
      await user.type(field(dialog, 'Pay link (optional)'), link)
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
      expect(field(dialog, 'Pay link (optional)'), link).toHaveAttribute('aria-invalid', 'true')
    }
    expect(api.mutations).toEqual([])
  })

  it('on add, half follows the due day until it is changed by hand', async () => {
    const user = userEvent.setup()
    installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)
    const half = () => within(dialog).getByRole('combobox', { name: 'Half' })
    const dueDay = field(dialog, 'Due day')

    await user.type(dueDay, '14')
    expect(half()).toHaveTextContent('First')
    await user.clear(dueDay)
    await user.type(dueDay, '15')
    expect(half()).toHaveTextContent('Second')
    await user.clear(dueDay)
    await user.type(dueDay, '1')
    expect(half()).toHaveTextContent('First')

    await choose(user, dialog, 'Half', 'Second half')
    await user.clear(dueDay)
    await user.type(dueDay, '3')
    expect(half()).toHaveTextContent('Second')
    await user.clear(dueDay)
    await user.type(dueDay, '20')
    await user.clear(dueDay)
    await user.type(dueDay, '2')
    expect(half()).toHaveTextContent('Second')
  })

  it('on edit, half does not follow the due day', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([makeBill({ id: 3, name: 'Card', dueDay: 28, half: 'first' })])
    renderRoute('/bills')

    await user.click(await screen.findByRole('button', { name: 'Edit Card' }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit bill' })
    const half = within(dialog).getByRole('combobox', { name: 'Half' })
    expect(half).toHaveTextContent('First')

    await user.clear(field(dialog, 'Due day'))
    await user.type(field(dialog, 'Due day'), '20')
    expect(half).toHaveTextContent('First')

    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(api.mutations).toHaveLength(1))
    expect(api.mutations[0]).toMatchObject({ method: 'PUT', url: '/api/bills/3', body: { dueDay: 20, half: 'first' } })
  })

  it('shows an API 400 message in the dialog and stays open', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    api.nextError = { status: 400, body: { error: 'payLink: must be an http:// or https:// URL with a host' } }
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), 'Gym')
    await user.type(field(dialog, 'Amount ($)'), '30')
    await user.type(field(dialog, 'Due day'), '3')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      'payLink: must be an http:// or https:// URL with a host',
    )
    expect(screen.getByRole('dialog', { name: 'Add bill' })).toBeInTheDocument()
    expect(field(dialog, 'Name')).toHaveValue('Gym')

    // a retry that succeeds closes the dialog
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(await screen.findByText('Gym')).toBeInTheDocument()
  })

  it('Cancel closes without saving and the next add starts empty', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([makeBill({ id: 1, name: 'Rent' })])
    renderRoute('/bills')
    let dialog = await openAddDialog(user)
    await user.type(field(dialog, 'Name'), 'Draft')
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

    dialog = await openAddDialog(user)
    expect(field(dialog, 'Name')).toHaveValue('')
    expect(api.mutations).toEqual([])
  })

  describe('installment bills', () => {
    it('shows Remaining balance and End date only for Installment, and hides Due month', async () => {
      const user = userEvent.setup()
      installFakeBillsApi([])
      renderRoute('/bills')
      const dialog = await openAddDialog(user)

      expect(within(dialog).queryByLabelText('Remaining balance ($)')).not.toBeInTheDocument()
      expect(within(dialog).queryByLabelText('End date')).not.toBeInTheDocument()
      await choose(user, dialog, 'Kind', 'Installment')
      expect(field(dialog, 'Remaining balance ($)')).toBeInTheDocument()
      expect(field(dialog, 'End date')).toHaveAttribute('type', 'date')
      expect(within(dialog).queryByRole('combobox', { name: 'Due month' })).not.toBeInTheDocument()
      await choose(user, dialog, 'Kind', 'Annual')
      expect(within(dialog).queryByLabelText('Remaining balance ($)')).not.toBeInTheDocument()
      expect(within(dialog).queryByLabelText('End date')).not.toBeInTheDocument()
      expect(within(dialog).getByRole('combobox', { name: 'Due month' })).toBeInTheDocument()
    })

    it('requires both fields, showing each error in place', async () => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([])
      renderRoute('/bills')
      const dialog = await openAddDialog(user)

      await user.type(field(dialog, 'Name'), 'Car loan')
      await user.type(field(dialog, 'Amount ($)'), '120')
      await user.type(field(dialog, 'Due day'), '10')
      await choose(user, dialog, 'Kind', 'Installment')
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

      expect(field(dialog, 'Remaining balance ($)')).toHaveAccessibleDescription('Enter the remaining balance.')
      expect(field(dialog, 'Remaining balance ($)')).toHaveAttribute('aria-invalid', 'true')
      expect(field(dialog, 'End date')).toHaveAccessibleDescription('Enter the end date.')
      expect(field(dialog, 'End date')).toHaveAttribute('aria-invalid', 'true')
      expect(api.mutations).toEqual([])

      await user.type(field(dialog, 'Remaining balance ($)'), '1.234')
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
      expect(field(dialog, 'Remaining balance ($)')).toHaveAccessibleDescription(
        'Enter a dollar amount of 0 or more, with at most 2 decimal places.',
      )
      expect(api.mutations).toEqual([])
    })

    it('sends the balance in cents and the end date, with no due month', async () => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([])
      renderRoute('/bills')
      const dialog = await openAddDialog(user)

      await user.type(field(dialog, 'Name'), 'Car loan')
      await user.type(field(dialog, 'Amount ($)'), '120')
      await choose(user, dialog, 'Kind', 'Installment')
      await user.type(field(dialog, 'Remaining balance ($)'), '4,200.5')
      fireEvent.change(field(dialog, 'End date'), { target: { value: '2027-03-10' } })
      await user.type(field(dialog, 'Due day'), '10')
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(api.mutations).toEqual([
        {
          method: 'POST',
          url: '/api/bills',
          body: {
            name: 'Car loan',
            amountCents: 12000,
            kind: 'installment',
            dueDay: 10,
            dueMonth: null,
            half: 'first',
            payLink: null,
            countsTowardLeftover: true,
            remainingBalanceCents: 420050,
            endDate: '2027-03-10',
          },
        },
      ])
    })

    it('editing an installment bill prefills both fields', async () => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([
        makeBill({
          id: 3,
          name: 'Car loan',
          amountCents: 12000,
          kind: 'installment',
          dueDay: 10,
          remainingBalanceCents: 420000,
          endDate: '2027-03-10',
        }),
      ])
      renderRoute('/bills')
      await user.click(await screen.findByRole('button', { name: 'Edit Car loan' }))
      const dialog = await screen.findByRole('dialog', { name: 'Edit bill' })

      expect(within(dialog).getByRole('combobox', { name: 'Kind' })).toHaveTextContent('Installment')
      expect(field(dialog, 'Remaining balance ($)')).toHaveValue('4200.00')
      expect(field(dialog, 'End date')).toHaveValue('2027-03-10')

      await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))
      await waitFor(() => expect(api.mutations).toHaveLength(1))
      expect(api.mutations[0].body).toMatchObject({
        kind: 'installment',
        remainingBalanceCents: 420000,
        endDate: '2027-03-10',
        dueMonth: null,
      })
    })

    it('switching an installment bill to Monthly sends null balance and end date', async () => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([
        makeBill({ id: 3, name: 'Car loan', kind: 'installment', remainingBalanceCents: 100, endDate: '2027-03-10' }),
      ])
      renderRoute('/bills')
      await user.click(await screen.findByRole('button', { name: 'Edit Car loan' }))
      const dialog = await screen.findByRole('dialog', { name: 'Edit bill' })
      await choose(user, dialog, 'Kind', 'Monthly')
      await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))
      await waitFor(() => expect(api.mutations).toHaveLength(1))
      expect(api.mutations[0].body).toMatchObject({ kind: 'monthly', remainingBalanceCents: null, endDate: null })
    })

    it('shows an API field error in the dialog', async () => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([])
      renderRoute('/bills')
      const dialog = await openAddDialog(user)
      await user.type(field(dialog, 'Name'), 'Car loan')
      await user.type(field(dialog, 'Amount ($)'), '120')
      await user.type(field(dialog, 'Due day'), '10')
      await choose(user, dialog, 'Kind', 'Installment')
      await user.type(field(dialog, 'Remaining balance ($)'), '50')
      fireEvent.change(field(dialog, 'End date'), { target: { value: '2027-03-10' } })
      api.nextError = { status: 400, body: { error: 'endDate: must be a real calendar date written YYYY-MM-DD' } }
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))
      expect(await within(dialog).findByRole('alert')).toHaveTextContent('endDate: must be a real calendar date')
    })
  })
})

// 0012-zero-amounts: a $0.00 bill (a card with no balance, a paused subscription).
describe('BillDialog zero amounts', () => {
  it('the Amount field has no 0.00 placeholder, so an empty field never looks like $0.00', async () => {
    const user = userEvent.setup()
    installFakeBillsApi([makeBill({ id: 3, name: 'Card', amountCents: 4599 })])
    renderRoute('/bills')

    const add = await openAddDialog(user)
    expect(field(add, 'Amount ($)')).toHaveValue('')
    expect(field(add, 'Amount ($)')).not.toHaveAttribute('placeholder', expect.stringMatching(/0\.00/))
    await user.click(within(add).getByRole('button', { name: 'Cancel' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())

    await user.click(await screen.findByRole('button', { name: 'Edit Card' }))
    const edit = await screen.findByRole('dialog', { name: 'Edit bill' })
    await user.clear(field(edit, 'Amount ($)'))
    expect(field(edit, 'Amount ($)')).toHaveValue('')
    expect(field(edit, 'Amount ($)')).not.toHaveAttribute('placeholder', expect.stringMatching(/0\.00/))
  })

  it.each(['0', '0.00', '$0.00', '.00', '0.'])(
    'Add bill accepts %j as $0.00: sends amountCents 0, closes, and lists $0.00',
    async (amount) => {
      const user = userEvent.setup()
      const api = installFakeBillsApi([])
      renderRoute('/bills')
      const dialog = await openAddDialog(user)

      await user.type(field(dialog, 'Name'), 'Paused sub')
      await user.type(field(dialog, 'Amount ($)'), amount)
      await user.type(field(dialog, 'Due day'), '5')
      await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

      await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
      expect(api.mutations).toHaveLength(1)
      expect(api.mutations[0]).toMatchObject({ method: 'POST', url: '/api/bills', body: { name: 'Paused sub', amountCents: 0 } })
      const first = await screen.findByRole('region', { name: 'First half' })
      const item = within(first).getByText('Paused sub').closest('li')!
      expect(within(item).getByText('$0.00')).toBeInTheDocument()
    },
  )

  it('Edit shows 0.00 for a $0.00 bill; 12.34 then back to 0.00 saves each time', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([makeBill({ id: 7, name: 'Card', amountCents: 0, dueDay: 5 })])
    renderRoute('/bills')
    const first = await screen.findByRole('region', { name: 'First half' })
    const item = () => within(within(first).getByText('Card').closest('li')!)
    expect(item().getByText('$0.00')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Edit Card' }))
    let dialog = await screen.findByRole('dialog', { name: 'Edit bill' })
    expect(field(dialog, 'Amount ($)')).toHaveValue('0.00')
    await user.clear(field(dialog, 'Amount ($)'))
    await user.type(field(dialog, 'Amount ($)'), '12.34')
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(await item().findByText('$12.34')).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Edit Card' }))
    dialog = await screen.findByRole('dialog', { name: 'Edit bill' })
    expect(field(dialog, 'Amount ($)')).toHaveValue('12.34')
    await user.clear(field(dialog, 'Amount ($)'))
    await user.type(field(dialog, 'Amount ($)'), '0.00')
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(await item().findByText('$0.00')).toBeInTheDocument()

    expect(api.mutations.map((m) => [m.method, m.url, (m.body as { amountCents: number }).amountCents])).toEqual([
      ['PUT', '/api/bills/7', 1234],
      ['PUT', '/api/bills/7', 0],
    ])
  })

  it('an Installment bill accepts $0.00 for Amount and Remaining balance; neither has a 0.00 placeholder', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([])
    renderRoute('/bills')
    const dialog = await openAddDialog(user)

    await user.type(field(dialog, 'Name'), 'Paid-off card')
    await user.type(field(dialog, 'Amount ($)'), '0.00')
    await choose(user, dialog, 'Kind', 'Installment')
    expect(field(dialog, 'Remaining balance ($)')).not.toHaveAttribute('placeholder', expect.stringMatching(/0\.00/))
    await user.type(field(dialog, 'Remaining balance ($)'), '0')
    fireEvent.change(field(dialog, 'End date'), { target: { value: '2027-03-10' } })
    await user.type(field(dialog, 'Due day'), '10')
    await user.click(within(dialog).getByRole('button', { name: 'Save bill' }))

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument())
    expect(api.mutations).toHaveLength(1)
    expect(api.mutations[0].body).toMatchObject({ kind: 'installment', amountCents: 0, remainingBalanceCents: 0 })
  })

  it('a cleared Amount on edit is not $0.00: it shows Enter an amount. and sends nothing', async () => {
    const user = userEvent.setup()
    const api = installFakeBillsApi([makeBill({ id: 3, name: 'Card', amountCents: 4599 })])
    renderRoute('/bills')
    await user.click(await screen.findByRole('button', { name: 'Edit Card' }))
    const dialog = await screen.findByRole('dialog', { name: 'Edit bill' })

    await user.clear(field(dialog, 'Amount ($)'))
    await user.click(within(dialog).getByRole('button', { name: 'Save changes' }))

    expect(field(dialog, 'Amount ($)')).toHaveAccessibleDescription('Enter an amount.')
    expect(field(dialog, 'Amount ($)')).toHaveAttribute('aria-invalid', 'true')
    expect(api.mutations).toEqual([])
    expect(screen.getByRole('dialog', { name: 'Edit bill' })).toBeInTheDocument()
  })
})
