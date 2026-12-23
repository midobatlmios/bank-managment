import { baseApi } from '../../api/baseApi'
import type { FetchBaseQueryError, FetchBaseQueryMeta } from '@reduxjs/toolkit/query'
import type { Page } from '../../api/page'
import { fileNameFrom, saveFile, startsWithBom, UTF8_BOM } from '../../download/saveFile'

// What GET /api/accounts/my and POST /api/accounts return (AccountResponse in the ledger).
// Amounts arrive as JSON numbers and are only shown, never added up here: sums of money stay
// on the server, as BigDecimal (DESIGN §3, rule 6).
export interface Account {
  id: number
  accountNumber: string
  ownerUserId: number
  ownerDisplayName: string
  productCode: string
  currency: string
  balance: number
  overdraftLimit: number
  dailyTransferLimit: number
  perTransferLimit: number
  status: 'ACTIVE' | 'CLOSED'
  openedAt: string
  closedAt: string | null
  frozen: boolean
  /** Staff only (§8.3): the account's unreleased freezes. Empty, or left out, for its owner. */
  activeFreezes?: AccountFreeze[]
}

// A debit block (DESIGN §5.3, AccountFreezeResponse). An account is frozen while it has at least
// one active freeze; each is released on its own. FRAUD: externalRef is the alert's id.
export interface AccountFreeze {
  id: number
  accountId: number
  type: 'MANUAL' | 'FRAUD' | 'NEGATIVE_BALANCE'
  reason: string
  externalRef: string | null
  createdBy: number | null
  createdAt: string
  releasedAt: string | null
  releasedBy: number | null
  releaseNote: string | null
}

// One line of the staff account search (AccountSearchResult in the ledger): no limits.
export interface AccountSearchResult {
  id: number
  accountNumber: string
  ownerUserId: number
  ownerDisplayName: string
  productCode: string
  currency: string
  balance: number
  status: 'ACTIVE' | 'CLOSED'
  frozen: boolean
  openedAt: string
}

// A "tag" names a piece of cached data. getMyAccounts says "I hold the Accounts", and
// openAccount says "I changed them": RTK Query then fetches the list again by itself, so the
// new account (balance 0.00) appears without the page doing anything.
// One line of a statement (StatementLine in the ledger): one posting on this account.
// On a customer account CREDIT is money in and DEBIT money out (a customer account is a
// liability of the bank, DESIGN §3).
export interface StatementLine {
  postingId: number
  createdAt: string
  entryType: string
  direction: 'DEBIT' | 'CREDIT'
  amount: number
  balanceAfter: number
  currency: string
  description: string
  reference: string
}

// What GET /api/accounts/lookup shows (DESIGN §8.3): enough to check "this is the person I
// want to pay", nothing more. The name is masked by the server ("Amina B.").
export interface AccountLookup {
  accountNumber: string
  ownerDisplayName: string
  currency: string
}

// GET /api/accounts/{id}/balance-history (task 7B.6): the balance at the end of each bank
// day, oldest first; the last day is today, whose value is the balance now.
export interface BalanceHistory {
  accountId: number
  currency: string
  days: { date: string; balance: number }[]
}

export const BALANCE_HISTORY_DAYS = 90

// GET /api/accounts/{id}/monthly-summary (task 7B.7): money in and out per calendar month
// (Casablanca time), oldest first; the last month is the current one, so far. Every month of the
// window is listed, with zeros when nothing happened.
export interface MonthlySummary {
  accountId: number
  currency: string
  /** month: "2026-12". postings: how many statement lines the month has. */
  months: { month: string; moneyIn: number; moneyOut: number; postings: number }[]
}

export const MONTHLY_SUMMARY_MONTHS = 12

export interface StatementQuery {
  accountId: number
  /** From 0, as the API counts. */
  page: number
  size: number
  /** Bank days (YYYY-MM-DD, Casablanca); "to" includes that whole day. */
  from?: string
  to?: string
}

const api = baseApi.enhanceEndpoints({ addTagTypes: ['Accounts'] })

export const accountsApi = api.injectEndpoints({
  endpoints: (build) => ({
    getMyAccounts: build.query<Account[], void>({
      query: () => '/api/accounts/my',
      providesTags: ['Accounts'],
    }),
    openAccount: build.mutation<Account, { productCode: string }>({
      query: (body) => ({ url: '/api/accounts', method: 'POST', body }),
      invalidatesTags: ['Accounts'],
    }),
    // Staff (7.23): POST /api/accounts/search, here only by owner. A POST that only reads, so a
    // query. Up to 100 a page (the server's maximum): a customer has a handful of accounts.
    searchAccounts: build.query<Page<AccountSearchResult>, { ownerUserId: number }>({
      query: ({ ownerUserId }) => ({
        url: '/api/accounts/search',
        method: 'POST',
        body: { ownerUserId, sortBy: 'openedAt', direction: 'ASC', size: 100 },
      }),
      providesTags: ['Accounts'],
    }),
    // EMPLOYEE only (not ADMIN): the same rules as a customer opening their own (§8.4: KYC
    // VERIFIED, user ACTIVE, product active, product's account limit), for a customer.
    openAccountForUser: build.mutation<Account, { userId: number; productCode: string }>({
      query: ({ userId, productCode }) => ({ url: `/api/accounts/for-user/${userId}`, method: 'POST', body: { productCode } }),
      invalidatesTags: ['Accounts'],
    }),
    getAccount: build.query<Account, number>({
      query: (id) => `/api/accounts/${id}`,
      providesTags: ['Accounts'],
    }),
    // ADMIN only (§8.4). Amounts are sent as typed strings ("8000.00"), never through a JS
    // number. 400 with a field error when perTransferLimit is above dailyTransferLimit.
    changeLimits: build.mutation<Account, { accountId: number; dailyTransferLimit: string; perTransferLimit: string; overdraftLimit: string }>({
      query: ({ accountId, ...limits }) => ({ url: `/api/accounts/${accountId}/limits`, method: 'PUT', body: limits }),
      invalidatesTags: ['Accounts'],
    }),
    // The owner or an EMPLOYEE (not an ADMIN: the API's role). Only at balance 0, with no held
    // transfer and no cash operation waiting: else 409 INVALID_STATE saying which (§8.4).
    closeAccount: build.mutation<Account, number>({
      query: (accountId) => ({ url: `/api/accounts/${accountId}/close`, method: 'POST' }),
      invalidatesTags: ['Accounts'],
    }),
    // EMPLOYEE only: a MANUAL freeze (§8.3). Blocks money going out; money still comes in.
    freezeAccount: build.mutation<AccountFreeze, { accountId: number; reason: string }>({
      query: ({ accountId, reason }) => ({ url: `/api/accounts/${accountId}/freezes`, method: 'POST', body: { reason } }),
      invalidatesTags: ['Accounts'],
    }),
    // EMPLOYEE: MANUAL freezes only (else 403); ADMIN: any. 409: already released.
    releaseFreeze: build.mutation<AccountFreeze, { accountId: number; freezeId: number; note: string }>({
      query: ({ accountId, freezeId, note }) => ({ url: `/api/accounts/${accountId}/freezes/${freezeId}/release`, method: 'POST', body: { note } }),
      invalidatesTags: ['Accounts'],
    }),
    // 400: not a valid number of this bank. 404: no ACTIVE account has it, an answer the form
    // shows itself (SCREEN_404_ENDPOINTS keeps the central snackbar quiet).
    lookupAccount: build.query<AccountLookup, string>({
      query: (number) => ({ url: '/api/accounts/lookup', params: { number } }),
    }),
    // Tagged 'Accounts' like the balance on the card: a transfer or a deposit refreshes both
    // together, so the chart's last point never lags behind the balance next to it.
    getBalanceHistory: build.query<BalanceHistory, { accountId: number; days?: number }>({
      query: ({ accountId, days = BALANCE_HISTORY_DAYS }) => ({ url: `/api/accounts/${accountId}/balance-history`, params: { days } }),
      providesTags: ['Accounts'],
    }),
    // Tagged 'Accounts' for the same reason: this month's bar moves together with the balance.
    getMonthlySummary: build.query<MonthlySummary, { accountId: number; months?: number }>({
      query: ({ accountId, months = MONTHLY_SUMMARY_MONTHS }) => ({ url: `/api/accounts/${accountId}/monthly-summary`, params: { months } }),
      providesTags: ['Accounts'],
    }),
    getStatement: build.query<Page<StatementLine>, StatementQuery>({
      // Empty filters are left out of the address, so the server sees "no limit".
      query: ({ accountId, page, size, from, to }) => ({
        url: `/api/accounts/${accountId}/statement`,
        params: { page, size, ...(from ? { from } : {}), ...(to ? { to } : {}) },
      }),
    }),
  }),
})

export interface StatementExport {
  accountId: number
  /** Both required by the server, at most 366 days apart (both days included). */
  from: string
  to: string
}

export const MAX_EXPORT_DAYS = 366

/** Days from "from" to "to", both included. YYYY-MM-DD strings are read as UTC days: exact. */
export function daysIncluded(from: string, to: string) {
  return (Date.parse(to) - Date.parse(from)) / 86_400_000 + 1
}

// The CSV download is a mutation (an action the user asks for), not a cached query: the file
// goes straight to the browser and is never kept in the Redux store.
const exportApi = accountsApi.injectEndpoints({
  endpoints: (build) => ({
    downloadStatement: build.mutation<null, StatementExport>({
      // queryFn: our own steps, still through the shared baseQuery (token, 401 → refresh → retry).
      async queryFn({ accountId, from, to }, _api, _extra, baseQuery) {
        const result = await baseQuery({
          url: `/api/accounts/${accountId}/statement/export`,
          params: { from, to },
          // The file's bytes exactly as sent: decoding and re-encoding text could change them.
          // An error answer is still JSON, for the usual error handling.
          responseHandler: (response) => (response.ok ? response.arrayBuffer() : response.json()),
        })
        if (result.error) {
          return { error: result.error as FetchBaseQueryError }
        }
        const bytes = new Uint8Array(result.data as ArrayBuffer)
        const filename = fileNameFrom((result.meta as FetchBaseQueryMeta | undefined)?.response?.headers.get('Content-Disposition') ?? null) ?? `statement-${from}-to-${to}.csv`
        saveFile(startsWithBom(bytes) ? [bytes] : [UTF8_BOM, bytes], filename, 'text/csv;charset=utf-8')
        return { data: null }
      },
    }),
  }),
})

export const { useDownloadStatementMutation } = exportApi

export const {
  useGetMyAccountsQuery,
  useOpenAccountMutation,
  useGetAccountQuery,
  useGetStatementQuery,
  useGetBalanceHistoryQuery,
  useGetMonthlySummaryQuery,
  useLookupAccountQuery,
  useSearchAccountsQuery,
  useOpenAccountForUserMutation,
  useFreezeAccountMutation,
  useChangeLimitsMutation,
  useCloseAccountMutation,
  useReleaseFreezeMutation,
} = accountsApi
