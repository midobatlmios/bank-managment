import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'
import { accountsApi } from '../accounts/accountsApi'

// What POST /api/transfers answers with 201 (COMPLETED) or 202 (ON_HOLD): TransferResponse.
// No fraud score here, on purpose (§8.5): only the hold reason.
export interface Transfer {
  id: number
  reference: string
  status: 'COMPLETED' | 'ON_HOLD' | 'REJECTED' | 'FAILED' | 'CANCELLED'
  fromAccountId: number
  amount: number
  currency: string
  description: string | null
  holdReason: 'FRAUD_REVIEW' | 'FRAUD_UNAVAILABLE' | null
  holdExpiresAt: string | null
  failureCode: string | null
  createdAt: string
  completedAt: string | null
}

export interface TransferRequest {
  fromAccountId: number
  toAccountNumber: string
  /** A string ("250.50"): it reaches the server's BigDecimal without passing through a JS number. */
  amount: string
  description: string
}

// §15: the same key is sent again only by these automatic retries, after "no answer" or a 5xx.
// Waits before retry 1 and 2. A setting object so tests can make them instant.
export const transferRetry = { delaysMs: [1000, 3000] }

const retriable = (error: FetchBaseQueryError) =>
  error.status === 'FETCH_ERROR' || error.status === 'TIMEOUT_ERROR' || (typeof error.status === 'number' && error.status >= 500)

export const transfersApi = accountsApi.injectEndpoints({
  endpoints: (build) => ({
    // Retries live inside one call, so the screen and the central error handler only ever see
    // the final answer (no snackbar per failed try).
    createTransfer: build.mutation<Transfer, { request: TransferRequest; idempotencyKey: string }>({
      async queryFn({ request, idempotencyKey }, _api, _extra, baseQuery) {
        const send = () =>
          baseQuery({ url: '/api/transfers', method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } })
        let result = await send()
        for (const delay of transferRetry.delaysMs) {
          if (!result.error || !retriable(result.error as FetchBaseQueryError)) break
          await new Promise((resolve) => setTimeout(resolve, delay))
          result = await send()
        }
        return result.error ? { error: result.error as FetchBaseQueryError } : { data: result.data as Transfer }
      },
      // Any answer may have moved money (or counted towards today's limit): balances again.
      invalidatesTags: ['Accounts'],
    }),
  }),
})

export const { useCreateTransferMutation } = transfersApi
