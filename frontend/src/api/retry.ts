import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'

// Money-moving POSTs (transfers, cash desk) carry an Idempotency-Key (DESIGN §5.1, §15). When
// no answer comes back, or the server broke (5xx), we can't know whether the money moved; sending
// the SAME key again is safe: the server either does it once or returns the answer it stored.

/** No answer at all, or a 5xx: the only answers worth sending again with the same key. */
export function retriable(error: FetchBaseQueryError): boolean {
  return error.status === 'FETCH_ERROR' || error.status === 'TIMEOUT_ERROR' || (typeof error.status === 'number' && error.status >= 500)
}

/**
 * Calls `send`, and again after each delay while the answer is retriable. Returns the last answer.
 * The retries live inside one call, so the screen and the central error handler only see the
 * final answer (no snackbar per failed try).
 */
export async function sendWithRetries<T extends { error?: unknown }>(send: () => T | PromiseLike<T>, delaysMs: number[]): Promise<T> {
  let result = await send()
  for (const delay of delaysMs) {
    if (!result.error || !retriable(result.error as FetchBaseQueryError)) break
    await new Promise((resolve) => setTimeout(resolve, delay))
    result = await send()
  }
  return result
}
