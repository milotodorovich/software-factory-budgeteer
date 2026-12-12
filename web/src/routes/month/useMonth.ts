import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ApiError } from '@/api/client'
import {
  createIncome,
  createMonth,
  deleteIncome,
  getMonth,
  updateIncome,
  type IncomeInput,
} from '@/api/months'

export const monthQueryKey = (ym: string) => ['month', ym] as const

/** Budget month `ym`: the month, null when it does not exist yet, or an error. */
export function useMonth(ym: string) {
  return useQuery({
    queryKey: monthQueryKey(ym),
    queryFn: () => getMonth(ym),
  })
}

function useRefetchMonth(ym: string) {
  const queryClient = useQueryClient()
  return () => queryClient.invalidateQueries({ queryKey: monthQueryKey(ym) })
}

/**
 * Creates budget month `ym` and shows it. A 409 (created meanwhile, e.g. in
 * another tab) is not an error: the month is refetched and shown.
 */
export function useCreateMonth(ym: string) {
  const queryClient = useQueryClient()
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: () => createMonth(ym),
    onSuccess: (month) => {
      queryClient.setQueryData(monthQueryKey(ym), month)
      queryClient.invalidateQueries({ queryKey: ['months'] })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) return refetch()
    },
  })
}

/** Adds an income entry (no id) or changes one (with id), then refetches the month. */
export function useSaveIncome(ym: string) {
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: IncomeInput }) =>
      id === undefined
        ? createIncome(ym, input)
        : updateIncome(ym, id, { amountCents: input.amountCents, label: input.label }),
    onSuccess: refetch,
  })
}

/** Removes an income entry, then refetches the month. */
export function useDeleteIncome(ym: string) {
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: (id: number) => deleteIncome(ym, id),
    onSuccess: refetch,
  })
}
