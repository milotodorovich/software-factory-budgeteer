import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  archiveBill,
  createBill,
  listBills,
  unarchiveBill,
  updateBill,
  type BillInput,
} from '@/api/bills'

export const billsQueryKey = ['bills'] as const

/** The bills list; archived bills are included only when asked for. */
export function useBills(includeArchived: boolean) {
  return useQuery({
    queryKey: [...billsQueryKey, { includeArchived }],
    queryFn: () => listBills(includeArchived),
    // Keep showing the current list while the other one loads (Show archived toggle).
    placeholderData: keepPreviousData,
  })
}

function useInvalidateBills() {
  const queryClient = useQueryClient()
  return () => queryClient.invalidateQueries({ queryKey: billsQueryKey })
}

/** Creates a bill (no id) or replaces one (with id), then refetches every bills list. */
export function useSaveBill() {
  const invalidate = useInvalidateBills()
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: BillInput }) =>
      id === undefined ? createBill(input) : updateBill(id, input),
    onSuccess: invalidate,
  })
}

/** Archives (active: false) or unarchives (active: true) a bill, then refetches. */
export function useSetBillActive() {
  const invalidate = useInvalidateBills()
  return useMutation({
    mutationFn: ({ id, active }: { id: number; active: boolean }) =>
      active ? unarchiveBill(id) : archiveBill(id),
    onSuccess: invalidate,
  })
}
