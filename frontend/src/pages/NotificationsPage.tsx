import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import FormControlLabel from '@mui/material/FormControlLabel'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Switch from '@mui/material/Switch'
import Typography from '@mui/material/Typography'
import { useEffect } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import {
  useGetMyNotificationsQuery,
  useGetUnreadCountQuery,
  useMarkAllReadMutation,
  useMarkReadMutation,
  type AppNotification,
} from '../features/notifications/notificationsApi'
import { formatDateTime } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const NOTIFICATIONS_PAGE_SIZE = 20

// The inbox: in-app notifications, newest first. Page and "unread only" live in the address.
// The unread count is the server's (GET unread-count), fetched again after every change.
export function NotificationsPage() {
  const dispatch = useAppDispatch()
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const unreadOnly = params.get('unread') === '1'

  const { data, isFetching, isError } = useGetMyNotificationsQuery({ page: page - 1, size: NOTIFICATIONS_PAGE_SIZE, unreadOnly })
  const { data: unread } = useGetUnreadCountQuery()
  const [markAllRead, { isLoading: markingAll }] = useMarkAllReadMutation()

  // A page past the end (an old link, or fewer after marking read with "unread only"): the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  async function onMarkAll() {
    try {
      await markAllRead().unwrap()
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <>
      <PageHeader
        title="Notifications"
        action={
          <Button component={RouterLink} to="/notifications/settings">
            Notification settings
          </Button>
        }
      />

      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ alignItems: { sm: 'center' }, mb: 2 }}>
        <Typography role="status" aria-label="Unread notifications">
          {unread === undefined ? '' : unread.count === 0 ? 'Nothing unread.' : `${unread.count} unread`}
        </Typography>
        <Button variant="outlined" size="small" onClick={onMarkAll} disabled={markingAll || !unread || unread.count === 0}>
          Mark all as read
        </Button>
        <FormControlLabel
          control={
            <Switch
              checked={unreadOnly}
              onChange={(e) =>
                setParams(() => {
                  const p = new URLSearchParams()
                  if (e.target.checked) p.set('unread', '1')
                  return p // a new filter starts at page 1
                })
              }
            />
          }
          label="Unread only"
        />
      </Stack>

      {isError && (
        <Alert severity="info" role="status">
          Your notifications could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Loading your notifications" rows={4} rowHeight={72} />}
      {data && data.totalElements === 0 && (
        <EmptyState
          text={unreadOnly ? 'No unread notifications.' : 'No notifications yet.'}
          hint={unreadOnly ? 'You have read everything.' : 'Messages about your account and transfers will show here.'}
        />
      )}
      {data && data.totalElements > 0 && (
        <>
          <Stack component="ul" spacing={1} aria-label="Notifications" sx={{ listStyle: 'none', p: 0, m: 0, maxWidth: 720, opacity: isFetching ? 0.6 : 1 }}>
            {data.content.map((n) => (
              <NotificationItem key={n.id} notification={n} />
            ))}
          </Stack>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((q) => (p === 1 ? q.delete('page') : q.set('page', String(p)), q))}
              aria-label="Notification pages"
            />
          )}
        </>
      )}
    </>
  )
}

function NotificationItem({ notification: n }: { notification: AppNotification }) {
  const dispatch = useAppDispatch()
  const [markRead, { isLoading }] = useMarkReadMutation()
  const isUnread = n.readAt === null

  async function onMarkRead() {
    try {
      await markRead(n.id).unwrap()
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Paper
      component="li"
      variant="outlined"
      aria-label={`${isUnread ? 'Unread: ' : ''}${n.title}`}
      sx={{ p: 2, borderLeft: 4, borderLeftColor: isUnread ? 'primary.main' : 'divider' }}
    >
      <Stack direction="row" spacing={2} sx={{ justifyContent: 'space-between', alignItems: 'baseline', flexWrap: 'wrap' }}>
        <Typography component="h2" variant="subtitle1" sx={{ fontWeight: isUnread ? 700 : 400 }}>
          {n.title}
        </Typography>
        <Typography variant="body2" color="text.secondary">
          {formatDateTime(n.createdAt)}
        </Typography>
      </Stack>
      <Typography variant="body2" sx={{ my: 1, whiteSpace: 'pre-line' }}>
        {n.message}
      </Typography>
      <Box sx={{ display: 'flex', gap: 1 }}>
        {/* Opening it counts as reading it. The read is sent without waiting: the page changes anyway. */}
        {n.link && (
          <Button component={RouterLink} to={n.link} size="small" onClick={() => isUnread && void markRead(n.id)}>
            Open
          </Button>
        )}
        {isUnread && (
          <Button size="small" onClick={onMarkRead} disabled={isLoading}>
            Mark as read
          </Button>
        )}
      </Box>
    </Paper>
  )
}
