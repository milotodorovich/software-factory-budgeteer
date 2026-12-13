import { describe, expect, it, vi } from 'vitest'
import { jsonResponse } from '@/test/render'
import {
  archiveBill,
  createBill,
  getBillHistory,
  listBills,
  unarchiveBill,
  updateBill,
  type Bill,
  type BillHistory,
  type BillInput,
} from './bills'
import { ApiError } from './client'

const input: BillInput = {
  name: 'Rent',
  amountCents: 150000,
  kind: 'monthly',
  dueDay: 1,
  dueMonth: null,
  half: 'first',
  payLink: null,
  countsTowardLeftover: true,
  remainingBalanceCents: null,
  endDate: null,
}
const bill: Bill = { ...input, id: 7, active: true }

function stubFetch(status: number, body: unknown) {
  const fetchMock = vi.fn().mockResolvedValue(jsonResponse(status, body))
  vi.stubGlobal('fetch', fetchMock)
  return fetchMock
}

function call(fetchMock: ReturnType<typeof vi.fn>) {
  const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit]
  return { url, method: init.method ?? 'GET', body: init.body, headers: init.headers as Record<string, string> }
}

describe('bills API functions', () => {
  it('createBill sends an installment bill with its balance and end date', async () => {
    const loanInput: BillInput = {
      ...input,
      name: 'Car loan',
      amountCents: 12000,
      kind: 'installment',
      remainingBalanceCents: 420000,
      endDate: '2027-03-10',
    }
    const fetchMock = stubFetch(201, { ...loanInput, id: 8, active: true })
    await expect(createBill(loanInput)).resolves.toMatchObject({ remainingBalanceCents: 420000, endDate: '2027-03-10' })
    expect(JSON.parse(call(fetchMock).body as string)).toEqual(loanInput)
  })

  it('listBills GETs /api/bills and unwraps the list', async () => {
    const fetchMock = stubFetch(200, { bills: [bill] })
    await expect(listBills()).resolves.toEqual([bill])
    expect(call(fetchMock)).toMatchObject({ url: '/api/bills', method: 'GET', body: undefined })
  })

  it('listBills(true) asks for archived bills too', async () => {
    const fetchMock = stubFetch(200, { bills: [] })
    await listBills(true)
    expect(call(fetchMock).url).toBe('/api/bills?includeArchived=true')
  })

  it('createBill POSTs the input as JSON', async () => {
    const fetchMock = stubFetch(201, bill)
    await expect(createBill(input)).resolves.toEqual(bill)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/bills', method: 'POST' })
    expect(JSON.parse(c.body as string)).toEqual(input)
    expect(c.headers['Content-Type']).toBe('application/json')
  })

  it('updateBill PUTs the input to /api/bills/:id', async () => {
    const fetchMock = stubFetch(200, bill)
    await updateBill(7, input)
    const c = call(fetchMock)
    expect(c).toMatchObject({ url: '/api/bills/7', method: 'PUT' })
    expect(JSON.parse(c.body as string)).toEqual(input)
  })

  it('archiveBill and unarchiveBill POST with no body', async () => {
    let fetchMock = stubFetch(200, { ...bill, active: false })
    await expect(archiveBill(7)).resolves.toMatchObject({ active: false })
    expect(call(fetchMock)).toMatchObject({ url: '/api/bills/7/archive', method: 'POST', body: undefined })

    fetchMock = stubFetch(200, bill)
    await expect(unarchiveBill(7)).resolves.toMatchObject({ active: true })
    expect(call(fetchMock)).toMatchObject({ url: '/api/bills/7/unarchive', method: 'POST', body: undefined })
  })

  it('a 400 throws an ApiError with the API message', async () => {
    stubFetch(400, { error: 'amountCents: should be at least 0' })
    const error = await createBill(input).catch((e: unknown) => e)
    expect(error).toBeInstanceOf(ApiError)
    expect((error as ApiError).status).toBe(400)
    expect((error as ApiError).message).toBe('amountCents: should be at least 0')
  })

  it('getBillHistory GETs /api/bills/:id/history', async () => {
    const history: BillHistory = {
      bill,
      lines: [{ month: '2026-12', lineId: 3, amountCents: 7500, half: 'first', dueDay: 20, status: 'paid' }],
    }
    const fetchMock = stubFetch(200, history)
    await expect(getBillHistory(7)).resolves.toEqual(history)
    expect(call(fetchMock)).toMatchObject({ url: '/api/bills/7/history', method: 'GET' })
  })

  it('getBillHistory exposes a 404 as an unknown bill (null), other errors throw', async () => {
    stubFetch(404, { error: 'bill not found' })
    await expect(getBillHistory(999999)).resolves.toBeNull()

    stubFetch(500, { error: 'internal error' })
    await expect(getBillHistory(7)).rejects.toMatchObject({ name: 'ApiError', status: 500 })
  })
})
