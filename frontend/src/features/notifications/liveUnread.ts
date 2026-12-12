import { useEffect } from 'react'
import { useAppDispatch } from '../../app/hooks'
import { notificationsApi } from './notificationsApi'

// Waits before reconnecting after a drop: longer each time, so a bank that is down isn't
// asked every second. Back to the first wait once a stream works again. A setting object,
// so tests can make the waits instant.
export const streamRetry = { delaysMs: [1000, 2000, 5000, 10_000, 30_000] }

/**
 * Keeps the unread count live while someone is logged in (DESIGN §10, task 7.20):
 * 1. a ticket (POST /stream-ticket, with the token: EventSource can't send one);
 * 2. the stream (GET /stream?ticket=…), which sends `unread-count` at once and after every change;
 * 3. each count goes into the same cache entry as GET unread-count, so the bell and the
 *    notifications page show the same number.
 * After a drop the page takes a NEW ticket itself: the browser's own retry would reuse the used
 * one and get 401. The stream also ends by itself after 30 minutes; that is handled the same way.
 */
export function useLiveUnreadCount(userId: number | undefined) {
  const dispatch = useAppDispatch()

  useEffect(() => {
    if (userId === undefined) return
    let stopped = false
    let source: EventSource | null = null
    let timer: ReturnType<typeof setTimeout> | undefined
    let failures = 0
    let lastCount: number | null = null

    function retryLater() {
      if (stopped) return
      const delays = streamRetry.delaysMs
      timer = setTimeout(connect, delays[Math.min(failures, delays.length - 1)])
      failures++
    }

    async function connect() {
      if (stopped) return
      let ticket: string
      try {
        ticket = (await dispatch(notificationsApi.endpoints.getStreamTicket.initiate()).unwrap()).ticket
      } catch {
        retryLater() // no snackbar: getStreamTicket is a quiet endpoint
        return
      }
      if (stopped) return // logged out (or the page left) while the ticket was on its way

      source = new EventSource(`/api/notifications/stream?ticket=${encodeURIComponent(ticket)}`)
      source.addEventListener('unread-count', (event) => {
        failures = 0 // this stream works
        const { count } = JSON.parse((event as MessageEvent<string>).data) as { count: number }
        dispatch(notificationsApi.util.upsertQueryData('getUnreadCount', undefined, { count }))
        // A different count means the inbox changed (a new notification, or read elsewhere):
        // an open notifications page fetches its list again. Not on the first count.
        if (lastCount !== null && count !== lastCount) dispatch(notificationsApi.util.invalidateTags(['Notifications']))
        lastCount = count
      })
      source.onerror = () => {
        // Close it, so the browser doesn't retry with the used ticket; then a new ticket.
        source?.close()
        source = null
        retryLater()
      }
    }

    void connect()
    return () => {
      stopped = true
      clearTimeout(timer)
      source?.close()
    }
  }, [userId, dispatch])
}
