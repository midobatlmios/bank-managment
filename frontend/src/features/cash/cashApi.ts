import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'
import type { Page } from '../../api/page'
import { sendWithRetries } from '../../api/retry'
import { accountsApi, type AccountSearchResult } from '../accounts/accountsApi'

export type CashOperationType = 'DEPOSIT' | 'WITHDRAWAL'

// CashOperationStatus in the ledger (DESIGN §7 cash_operations, §8.4 Cash desk).
export type CashOperationStatus = 'PENDING_APPROVAL' | 'COMPLETED' | 'REJECTED' | 'FAILED' | 'EXPIRED'

// CashOperationResponse: what POST /api/cash/deposits and /withdrawals answer, with 201
// (COMPLETED: the money moved) or 202 (PENDING_APPROVAL: 50,000 or more, a second person must
// approve it first, task 7.25). A refusal (INSUFFICIENT_FUNDS, ACCOUNT_FROZEN, ACCOUNT_CLOSED)
// comes back as a 422 error body, not as this.
export interface CashOperation {
  id: number
  reference: string
  type: CashOperationType
  accountId: number
  amount: number
  currency: string
  status: CashOperationStatus
  requestedBy: number
  approvedBy: number | null
  failureCode: string | null
  journalEntryId: number | null
  createdAt: string
  updatedAt: string
}

export interface CashRequest {
  type: CashOperationType
  accountId: number
  /** A string ("1000.00"): it reaches the server's BigDecimal without passing through a JS number. */
  amount: string
}

// §15: the same key is sent again by these automatic retries (no answer, 5xx), and by the
// screen's "Try again". A setting object so tests can make them instant.
export const cashRetry = { delaysMs: [1000, 3000] }

const PATHS: Record<CashOperationType, string> = { DEPOSIT: '/api/cash/deposits', WITHDRAWAL: '/api/cash/withdrawals' }

export type CashDecision = 'approve' | 'reject'

// Tag: the pending list. A new operation of 50,000+ and every decision change it.
const api = accountsApi.enhanceEndpoints({ addTagTypes: ['CashOperations'] })

export const cashApi = api.injectEndpoints({
  endpoints: (build) => ({
    // Staff (7.25): oldest first, the whole list (the server has no pages here: pending
    // operations expire after 24 h, so the list stays short).
    getPendingCashOperations: build.query<CashOperation[], void>({
      query: () => ({ url: '/api/cash/operations', params: { status: 'PENDING_APPROVAL' } }),
      providesTags: ['CashOperations'],
    }),
    // Four-eyes (§8.4): anyone on staff but the requester. Approve posts the money (200
    // COMPLETED), or fails with 422 and the operation becomes FAILED; reject moves nothing.
    // 409: a colleague decided first, or the 24 h ran out. Same key on retries, like a deposit.
    decideCashOperation: build.mutation<CashOperation, { id: number; decision: CashDecision; idempotencyKey: string }>({
      async queryFn({ id, decision, idempotencyKey }, _api, _extra, baseQuery) {
        const send = () => baseQuery({ url: `/api/cash/operations/${id}/${decision}`, method: 'POST', headers: { 'Idempotency-Key': idempotencyKey } })
        const result = await sendWithRetries(send, cashRetry.delaysMs)
        return result.error ? { error: result.error as FetchBaseQueryError } : { data: result.data as CashOperation }
      },
      // Any answer may have changed the list (409: someone else did); an approval changed a balance.
      invalidatesTags: ['CashOperations', 'Accounts'],
    }),
    // The account an employee typed the number of, through the staff search (an exact number:
    // at most one line). The search shows closed and frozen accounts too, so the screen can say
    // why no cash can go in or out, instead of "not found".
    findAccountByNumber: build.query<AccountSearchResult | null, string>({
      query: (accountNumber) => ({ url: '/api/accounts/search', method: 'POST', body: { accountNumber, size: 1 } }),
      transformResponse: (page: Page<AccountSearchResult>) => page.content[0] ?? null,
      providesTags: ['Accounts'],
    }),
    createCashOperation: build.mutation<CashOperation, { request: CashRequest; idempotencyKey: string }>({
      async queryFn({ request, idempotencyKey }, _api, _extra, baseQuery) {
        const send = () =>
          baseQuery({
            url: PATHS[request.type],
            method: 'POST',
            body: { accountId: request.accountId, amount: request.amount },
            headers: { 'Idempotency-Key': idempotencyKey },
          })
        const result = await sendWithRetries(send, cashRetry.delaysMs)
        return result.error ? { error: result.error as FetchBaseQueryError } : { data: result.data as CashOperation }
      },
      // A completed operation changed a balance; one of 50,000+ joined the pending list.
      invalidatesTags: ['Accounts', 'CashOperations'],
    }),
  }),
})

export const { useFindAccountByNumberQuery, useCreateCashOperationMutation, useGetPendingCashOperationsQuery, useDecideCashOperationMutation } = cashApi
