import type { FetchBaseQueryError } from '@reduxjs/toolkit/query'
import type { Page } from '../../api/page'
import { sendWithRetries } from '../../api/retry'
import { accountsApi } from '../accounts/accountsApi'

// TransferStatus in the ledger (DESIGN §8.1). CANCELLED: the customer cancelled a hold.
// EXPIRED: a hold whose 48 h ran out.
export type TransferStatus = 'COMPLETED' | 'ON_HOLD' | 'REJECTED' | 'FAILED' | 'CANCELLED' | 'EXPIRED'

// TransferResponse: what POST /api/transfers answers with 201 (COMPLETED) or 202 (ON_HOLD), and
// what the list and details return. No fraud score here, on purpose (§8.5): only the hold reason.
// No destination either: the response has the sending account only.
export interface Transfer {
  id: number
  reference: string
  status: TransferStatus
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

// POST /api/transfers/search (staff): every filter optional, newest first.
export interface TransferSearch {
  accountId?: number
  status?: TransferStatus
  /** From 0, as the API counts. */
  page: number
  size: number
}

export interface MyTransfersQuery {
  /** From 0, as the API counts. */
  page: number
  size: number
  status?: TransferStatus
  /** Bank days (YYYY-MM-DD, Casablanca); "to" includes that whole day. */
  from?: string
  to?: string
}

// Tags: the list is { Transfers, LIST }, one transfer is { Transfers, id }. A new transfer
// changes the list; a cancel changes that transfer and the list.
const api = accountsApi.enhanceEndpoints({ addTagTypes: ['Transfers'] })
const LIST = { type: 'Transfers', id: 'LIST' } as const

export const transfersApi = api.injectEndpoints({
  endpoints: (build) => ({
    getMyTransfers: build.query<Page<Transfer>, MyTransfersQuery>({
      // Empty filters are left out of the address, so the server sees "no limit".
      query: ({ page, size, status, from, to }) => ({
        url: '/api/transfers/my',
        params: { page, size, ...(status ? { status } : {}), ...(from ? { from } : {}), ...(to ? { to } : {}) },
      }),
      providesTags: [LIST],
    }),
    // Staff (7.26): a POST that only reads, so a query.
    searchTransfers: build.query<Page<Transfer>, TransferSearch>({
      query: (body) => ({ url: '/api/transfers/search', method: 'POST', body }),
      providesTags: [LIST],
    }),
    getTransfer: build.query<Transfer, number>({
      query: (id) => `/api/transfers/${id}`,
      providesTags: (_result, _error, id) => [{ type: 'Transfers', id }],
    }),
    // The link in a notification carries the reference, not the id (7B.12). The answer goes into
    // the details' cache too, so the details page it leads to doesn't ask a second time.
    getTransferByReference: build.query<Transfer, string>({
      query: (reference) => `/api/transfers/by-reference/${encodeURIComponent(reference)}`,
      async onQueryStarted(_reference, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          await dispatch(transfersApi.util.upsertQueryData('getTransfer', data.id, data))
        } catch {
          // Not found, or no answer: the page says so.
        }
      },
    }),
    // Owner only, and only while ON_HOLD (else 409 INVALID_STATE). No balance changes: a hold
    // never took the money (§8.5). The answer is the cancelled transfer: put it straight into
    // the details' cache, so the page shows CANCELLED without asking again.
    cancelTransfer: build.mutation<Transfer, number>({
      query: (id) => ({ url: `/api/transfers/${id}/cancel`, method: 'POST' }),
      async onQueryStarted(id, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(transfersApi.util.upsertQueryData('getTransfer', id, data))
        } catch {
          // A refusal: the screen shows it, and the invalidation below fetches the real state.
        }
      },
      invalidatesTags: (_result, error, id) => (error ? [{ type: 'Transfers', id }, LIST] : [LIST]),
    }),
    // Retries live inside one call, so the screen and the central error handler only ever see
    // the final answer (no snackbar per failed try).
    createTransfer: build.mutation<Transfer, { request: TransferRequest; idempotencyKey: string }>({
      async queryFn({ request, idempotencyKey }, _api, _extra, baseQuery) {
        const send = () =>
          baseQuery({ url: '/api/transfers', method: 'POST', body: request, headers: { 'Idempotency-Key': idempotencyKey } })
        const result = await sendWithRetries(send, transferRetry.delaysMs)
        return result.error ? { error: result.error as FetchBaseQueryError } : { data: result.data as Transfer }
      },
      // Any answer may have moved money (or counted towards today's limit): balances again,
      // and the transfer list has a new line.
      invalidatesTags: ['Accounts', LIST],
    }),
  }),
})

export const { useCreateTransferMutation, useGetMyTransfersQuery, useGetTransferQuery, useGetTransferByReferenceQuery, useCancelTransferMutation, useSearchTransfersQuery } = transfersApi
