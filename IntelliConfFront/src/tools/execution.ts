import type { LocationQuery } from 'vue-router'

// A transport retry reuses the same headers. Each deliberate submission gets a new key.
export function executionHeaders(query: LocationQuery) {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const key = Array.from(bytes, n => n.toString(16).padStart(2, '0')).join('')
  const headers: Record<string, string> = { 'X-Request-Id': key }
  if (query.fromTask) headers['X-Task-Id'] = String(query.fromTask)
  return headers
}
