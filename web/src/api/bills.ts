import { apiGet, apiSend } from './client'

export type BillKind = 'monthly' | 'annual'
export type Half = 'first' | 'second'

/** A recurring bill, as every /api/bills response returns it. Amounts are integer cents. */
export type Bill = {
  id: number
  name: string
  amountCents: number
  kind: BillKind
  dueDay: number
  /** 1-12 for annual bills, null for monthly ones. */
  dueMonth: number | null
  half: Half
  payLink: string | null
  countsTowardLeftover: boolean
  active: boolean
}

/** Body of a create or update. On create the API defaults a missing half from dueDay. */
export type BillInput = Omit<Bill, 'id' | 'active'>

export async function listBills(includeArchived = false): Promise<Bill[]> {
  const { bills } = await apiGet<{ bills: Bill[] }>(
    includeArchived ? '/bills?includeArchived=true' : '/bills',
  )
  return bills
}

export function createBill(input: BillInput): Promise<Bill> {
  return apiSend<Bill>('POST', '/bills', input)
}

export function updateBill(id: number, input: BillInput): Promise<Bill> {
  return apiSend<Bill>('PUT', `/bills/${id}`, input)
}

export function archiveBill(id: number): Promise<Bill> {
  return apiSend<Bill>('POST', `/bills/${id}/archive`)
}

export function unarchiveBill(id: number): Promise<Bill> {
  return apiSend<Bill>('POST', `/bills/${id}/unarchive`)
}
