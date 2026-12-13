import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { Half } from '@/api/bills'
import { ApiError } from '@/api/client'
import {
  createIncome,
  createMonth,
  createOneOff,
  deleteIncome,
  deleteOneOff,
  getMonth,
  moveLine,
  updateIncome,
  updateLine,
  updateOneOff,
  type BillStatus,
  type BudgetMonth,
  type IncomeInput,
  type LinePatch,
  type OneOffInput,
} from '@/api/months'
import { billsQueryKey } from '../bills/useBills'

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

/**
 * Adds a one-off line (no id) or edits one (with id; its half is not sent and
 * never changes here), then refetches the month, so the line, the totals and the
 * leftover all come from the API. Stays pending until the refetch is in.
 */
export function useSaveOneOff(ym: string) {
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: ({ id, input }: { id?: number; input: OneOffInput }) => {
      if (id === undefined) return createOneOff(ym, input)
      const { name, amountCents, dueDay, payLink, countsTowardLeftover } = input
      return updateOneOff(ym, id, { name, amountCents, dueDay, payLink, countsTowardLeftover })
    },
    onSuccess: refetch,
  })
}

/** Removes a one-off line, then refetches the month. */
export function useDeleteOneOff(ym: string) {
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: (id: number) => deleteOneOff(ym, id),
    onSuccess: refetch,
  })
}

/**
 * Moves line `id` to the other half of budget month `ym` (this month only; the
 * recurring bill keeps its half), then refetches the month so both halves'
 * lines and totals come from the API.
 */
export function useMoveLine(ym: string, id: number) {
  const refetch = useRefetchMonth(ym)
  return useMutation({
    mutationFn: (half: Half) => moveLine(ym, id, half),
    onSuccess: refetch,
  })
}

/** `month` with line `id`'s status set to `status` (a new object; halves and totals untouched). */
function withLineStatus(month: BudgetMonth, id: number, status: BillStatus): BudgetMonth {
  const half = (body: BudgetMonth['halves']['first']) => ({
    ...body,
    lines: body.lines.map((line) => (line.id === id ? { ...line, status } : line)),
  })
  return { ...month, halves: { first: half(month.halves.first), second: half(month.halves.second) } }
}

function findStatus(month: BudgetMonth | null | undefined, id: number): BillStatus | undefined {
  if (!month) return undefined
  return [...month.halves.first.lines, ...month.halves.second.lines].find((l) => l.id === id)?.status
}

const lineMutationKey = (ym: string) => ['month', ym, 'line'] as const

/**
 * Changes one line of budget month `ym` (PATCH /api/months/:ym/lines/:id).
 *
 * A status change is optimistic: the cached line shows the new status at once,
 * goes back to its previous status if the API refuses, and the month is
 * refetched when the request settles. An amount change is not optimistic (the
 * web app does no money math): the month is refetched after the API answers,
 * so the line, the totals and the leftover all come from the API.
 *
 * Changes to the same line run one after another (a mutation scope per line),
 * so quick clicks reach the API in order. While several lines' status changes
 * are in flight, only the last one to settle refetches, so a refetch never
 * shows another line's pending change reverted.
 *
 * A status change also invalidates the bills queries: marking an installment
 * line paid, or stepping it back, moves its bill's remaining balance, which the
 * Bills screen (and a bill's history) shows. The line's own installment figures
 * come back with the month refetch.
 */
export function useUpdateLine(ym: string, id: number) {
  const queryClient = useQueryClient()
  const key = monthQueryKey(ym)
  return useMutation({
    mutationKey: lineMutationKey(ym),
    scope: { id: `line-${ym}-${id}` },
    mutationFn: (patch: LinePatch) => updateLine(ym, id, patch),
    onMutate: async (patch) => {
      if (patch.status === undefined) return { previous: undefined }
      await queryClient.cancelQueries({ queryKey: key })
      const month = queryClient.getQueryData<BudgetMonth | null>(key)
      const previous = findStatus(month, id)
      if (month) queryClient.setQueryData(key, withLineStatus(month, id, patch.status))
      return { previous }
    },
    onError: (_error, _patch, context) => {
      // Roll back only this line, so other lines' pending changes are kept.
      const month = queryClient.getQueryData<BudgetMonth | null>(key)
      if (month && context?.previous) queryClient.setQueryData(key, withLineStatus(month, id, context.previous))
    },
    onSettled: (_line, _error, patch) => {
      if (patch.status !== undefined) queryClient.invalidateQueries({ queryKey: billsQueryKey })
      // An amount save always refetches, and stays pending until the API's new
      // totals are in the cache.
      if (patch.amountCents !== undefined) return queryClient.invalidateQueries({ queryKey: key })
      if (queryClient.isMutating({ mutationKey: lineMutationKey(ym) }) === 1) {
        return queryClient.invalidateQueries({ queryKey: key })
      }
    },
  })
}
