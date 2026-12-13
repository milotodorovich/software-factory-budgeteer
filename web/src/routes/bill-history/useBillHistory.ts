import { useQuery } from '@tanstack/react-query'
import { getBillHistory } from '@/api/bills'
import { billsQueryKey } from '../bills/useBills'

/** Under ['bills'], so saving or archiving a bill also refetches its history. */
export const billHistoryQueryKey = (id: number) => [...billsQueryKey, id, 'history'] as const

/**
 * Bill `id` with its line in every budget month it was copied into; null for an
 * unknown bill. Refetches on mount (default staleTime 0), so pay-run changes
 * show on the next visit.
 */
export function useBillHistory(id: number) {
  return useQuery({ queryKey: billHistoryQueryKey(id), queryFn: () => getBillHistory(id) })
}
