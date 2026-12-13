import { useQuery } from '@tanstack/react-query'
import { listHistory } from '@/api/history'

export const historyQueryKey = ['history'] as const

/**
 * Every stored budget month's totals, newest first. With the default staleTime
 * (0) the history refetches whenever the screen mounts, so edits made on the
 * Month screen show on the next visit.
 */
export function useHistory() {
  return useQuery({ queryKey: historyQueryKey, queryFn: listHistory })
}
