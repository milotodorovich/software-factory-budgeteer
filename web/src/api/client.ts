/** Error from an API call. `status` is null when the API could not be reached at all. */
export class ApiError extends Error {
  readonly status: number | null
  readonly body: unknown

  constructor(message: string, status: number | null, body?: unknown) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.body = body
  }
}

function errorMessage(body: unknown): string | undefined {
  if (body && typeof body === 'object' && 'error' in body && typeof body.error === 'string') {
    return body.error
  }
  return undefined
}

/** GET `/api${path}` and parse the JSON body. Non-2xx responses throw ApiError. */
export async function apiGet<T>(path: string): Promise<T> {
  let res: Response
  try {
    res = await fetch(`/api${path}`, { headers: { Accept: 'application/json' } })
  } catch (cause) {
    throw new ApiError('Cannot reach the API', null, cause)
  }

  let body: unknown = null
  try {
    body = await res.json()
  } catch {
    body = null
  }

  if (!res.ok) {
    throw new ApiError(errorMessage(body) ?? `HTTP ${res.status}`, res.status, body)
  }
  if (body === null) {
    throw new ApiError('The API returned an unreadable response', res.status)
  }
  return body as T
}
