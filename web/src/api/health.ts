import { apiGet } from './client'

/** Body of a 200 from GET /api/health. A 503 means the database is unavailable. */
export type Health = {
  status: 'ok'
  db: 'ok'
}

export function getHealth(): Promise<Health> {
  return apiGet<Health>('/health')
}
