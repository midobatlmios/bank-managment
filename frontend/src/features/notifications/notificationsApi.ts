import type { Page } from '../../api/page'
import { baseApi } from '../../api/baseApi'

// NotificationView in notification-service. Title and message come already written in the
// user's language (FR or EN templates, §10). `link` is a path in this app ("/accounts/810").
export interface AppNotification {
  id: number
  type: string
  title: string
  message: string
  link: string | null
  readAt: string | null
  createdAt: string
}

export interface NotificationsQuery {
  /** From 0, as the API counts. */
  page: number
  size: number
  unreadOnly?: boolean
}

// One line of GET/PUT /api/notifications/preferences. `security`: at least one channel must
// stay on (§10), the server refuses both off with 400.
export interface Preference {
  type: string
  inApp: boolean
  email: boolean
  security: boolean
}

// Two tags: the list and the unread count. Marking read changes both, so both are fetched
// again: the count shown is always the server's, never one counted here.
const api = baseApi.enhanceEndpoints({ addTagTypes: ['Notifications', 'UnreadCount', 'Preferences'] })

export const notificationsApi = api.injectEndpoints({
  endpoints: (build) => ({
    getMyNotifications: build.query<Page<AppNotification>, NotificationsQuery>({
      query: ({ page, size, unreadOnly }) => ({ url: '/api/notifications/my', params: { page, size, ...(unreadOnly ? { unreadOnly: true } : {}) } }),
      providesTags: ['Notifications'],
    }),
    getUnreadCount: build.query<{ count: number }, void>({
      query: () => '/api/notifications/my/unread-count',
      providesTags: ['UnreadCount'],
    }),
    // Safe to repeat: reading it again keeps the first readAt (§10).
    markRead: build.mutation<AppNotification, number>({
      query: (id) => ({ url: `/api/notifications/${id}/read`, method: 'PUT' }),
      invalidatesTags: ['Notifications', 'UnreadCount'],
    }),
    markAllRead: build.mutation<{ updated: number }, void>({
      query: () => ({ url: '/api/notifications/read-all', method: 'PUT' }),
      invalidatesTags: ['Notifications', 'UnreadCount'],
    }),
    // A one-time pass (30 s) to open the live stream: EventSource can't send the token (§10).
    getStreamTicket: build.mutation<{ ticket: string; expiresAt: string }, void>({
      query: () => ({ url: '/api/notifications/stream-ticket', method: 'POST' }),
    }),
    getPreferences: build.query<{ preferences: Preference[] }, void>({
      query: () => '/api/notifications/preferences',
      providesTags: ['Preferences'],
    }),
    // Sends only the types that changed; the answer is the whole list, put straight in the cache.
    updatePreferences: build.mutation<{ preferences: Preference[] }, { type: string; inApp: boolean; email: boolean }[]>({
      query: (preferences) => ({ url: '/api/notifications/preferences', method: 'PUT', body: { preferences } }),
      async onQueryStarted(_changes, { dispatch, queryFulfilled }) {
        try {
          const { data } = await queryFulfilled
          dispatch(notificationsApi.util.upsertQueryData('getPreferences', undefined, data))
        } catch {
          // A refusal: the page shows it and keeps the choices being edited.
        }
      },
    }),
  }),
})

export const {
  useGetMyNotificationsQuery,
  useGetUnreadCountQuery,
  useMarkReadMutation,
  useMarkAllReadMutation,
  useGetStreamTicketMutation,
  useGetPreferencesQuery,
  useUpdatePreferencesMutation,
} = notificationsApi

// Each type in plain words, for the settings page.
export const TYPE_LABELS: Record<string, string> = {
  WELCOME: 'Welcome',
  PROFILE_UPDATED: 'Profile changes',
  USER_STATUS_CHANGED: 'Login status changes',
  KYC_UPDATED: 'Identity check',
  PASSWORD_CHANGED: 'Password changed',
  ACCOUNT_OPENED: 'Account opened',
  ACCOUNT_FROZEN: 'Account frozen',
  ACCOUNT_UNFROZEN: 'Account unfrozen',
  ACCOUNT_CLOSED: 'Account closed',
  CASH_COMPLETED: 'Cash deposits and withdrawals',
  TRANSFER_SENT: 'Transfer sent',
  TRANSFER_RECEIVED: 'Money received',
  TRANSFER_HELD: 'Transfer on hold',
  TRANSFER_REJECTED: 'Transfer refused',
  TRANSFER_FAILED: 'Transfer not sent',
  FRAUD_ALERT: 'Security alert',
  FRAUD_ALERT_RESOLVED: 'Security alert decided',
  KYC_TO_REVIEW: 'Identity checks to review',
  CASH_APPROVAL_NEEDED: 'Cash operations to approve',
  FRAUD_ALERT_ASSIGNED: 'Alerts assigned to me',
  RECONCILIATION_FAILED: 'Reconciliation failed',
  BROADCAST: 'Messages from the bank',
}
