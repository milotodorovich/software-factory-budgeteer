import { useQuery } from '@tanstack/react-query'
import { getHealth } from '@/api/health'

export const healthQueryKey = ['health'] as const

export function useHealth() {
  return useQuery({
    queryKey: healthQueryKey,
    queryFn: getHealth,
    // Show a failure straight away instead of retrying in the background.
    retry: false,
  })
}
