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

async function request<T>(path: string, init: RequestInit): Promise<T> {
  let res: Response
  try {
    res = await fetch(`/api${path}`, init)
  } catch (cause) {
    throw new ApiError('Cannot reach the API', null, cause)
  }

  // 204 No Content (e.g. a DELETE) has no body to parse.
  if (res.status === 204) return undefined as T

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

/** GET `/api${path}` and parse the JSON body. Non-2xx responses throw ApiError. */
export function apiGet<T>(path: string): Promise<T> {
  return request<T>(path, { headers: { Accept: 'application/json' } })
}

/**
 * Sends `method` to `/api${path}`, with `body` as JSON when given, and parses the
 * JSON response (undefined for a 204). Non-2xx responses throw ApiError carrying
 * the API's `error`.
 */
export function apiSend<T>(method: 'POST' | 'PUT' | 'PATCH' | 'DELETE', path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = { Accept: 'application/json' }
  const init: RequestInit = { method, headers }
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    init.body = JSON.stringify(body)
  }
  return request<T>(path, init)
}
