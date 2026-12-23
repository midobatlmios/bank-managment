import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogContentText from '@mui/material/DialogContentText'
import DialogTitle from '@mui/material/DialogTitle'
import Link from '@mui/material/Link'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { useEffect, useRef, useState } from 'react'
import { Link as RouterLink, Navigate, useParams, useSearchParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useAnswerAlertMutation, useGetMyAlertsQuery, waitsForCustomer, type AlertStatus, type CustomerAlert, type CustomerResponse } from '../features/fraud/alertsApi'
import { bankToday, formatDateTime } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const ALERTS_PAGE_SIZE = 20

const STATUS_TEXT: Record<AlertStatus, { label: string; color: 'warning' | 'info' | 'error' | 'success' }> = {
  OPEN: { label: 'Waiting for the bank', color: 'warning' },
  INVESTIGATING: { label: 'Being checked', color: 'info' },
  CONFIRMED_FRAUD: { label: 'Confirmed as fraud', color: 'error' },
  FALSE_POSITIVE: { label: 'Cleared', color: 'success' },
}

const ANSWER_TEXT: Record<CustomerResponse, string> = {
  CONFIRMED_BY_CUSTOMER: 'You said this transfer was yours.',
  DENIED_BY_CUSTOMER: 'You said this transfer was not yours. Your account was frozen to protect it.',
}

// "Was this you?" (DESIGN §9): the bank's checks stopped a transfer, and the customer can say
// whether they made it. One answer per alert, and it can't be changed: the server refuses a
// second one with 409.
//
// ?alert=<id> marks one alert: the notification's link /alerts/<id> comes here (task 7B.12).
export function AlertsPage() {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useGetMyAlertsQuery(
    { page: page - 1, size: ALERTS_PAGE_SIZE },
    // Fresh when opened: the alert a notification just announced isn't in a list read before it.
    { refetchOnMountOrArgChange: true },
  )
  const marked = params.get('alert')

  // A page past the end (an old link): go to the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  return (
    <>
      <PageHeader
        title="Security alerts"
        back={{ to: '/', label: 'My accounts' }}
        help="When one of your transfers looks unusual, the bank asks you here whether you made it."
      />

      {isError && (
        <Alert severity="info" role="status">
          Your alerts could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Loading your alerts" rowHeight={120} />}
      {data && data.totalElements === 0 && <EmptyState text="No alerts. Nothing needs your attention." />}
      {data && !isFetching && marked && !data.content.some((a) => String(a.id) === marked) && (
        <Alert severity="info" sx={{ mb: 2, maxWidth: 640 }}>
          The alert you opened is not in your list.
        </Alert>
      )}
      {data && data.totalElements > 0 && (
        <>
          <Stack component="ul" spacing={2} sx={{ listStyle: 'none', p: 0, m: 0, maxWidth: 640, opacity: isFetching ? 0.6 : 1 }}>
            {data.content.map((alert) => (
              <AlertCard key={alert.id} alert={alert} marked={String(alert.id) === marked} />
            ))}
          </Stack>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((q) => (q.delete('alert'), p === 1 ? q.delete('page') : q.set('page', String(p)), q))}
              aria-label="Alert pages"
            />
          )}
        </>
      )}
    </>
  )
}

// The API's largest page: a customer has a handful of alerts, so one call sees them all.
const ALERTS_TO_SEARCH = 100

/**
 * /alerts/:alertId, the link in a fraud notification (task 7B.12, DESIGN §10): the alerts list,
 * on the page that holds this alert, with it marked. The customer API has no single-alert call,
 * so its place is found in the list (newest first, the same order as the page).
 */
export function AlertLink() {
  const { alertId = '' } = useParams()
  const { data, isError, isFetching } = useGetMyAlertsQuery({ page: 0, size: ALERTS_TO_SEARCH }, { refetchOnMountOrArgChange: true })
  if (isFetching || (!data && !isError)) {
    return (
      <>
        <PageHeader title="Security alerts" back={{ to: '/', label: 'My accounts' }} />
        <LoadingState label="Loading your alerts" rowHeight={120} />
      </>
    )
  }
  const index = data?.content.findIndex((a) => String(a.id) === alertId) ?? -1
  const page = Math.floor(index / ALERTS_PAGE_SIZE) + 1 // not found (-1) gives page 0: no page
  return <Navigate to={`/alerts?${page > 1 ? `page=${page}&` : ''}alert=${encodeURIComponent(alertId)}`} replace />
}

function AlertCard({ alert, marked }: { alert: CustomerAlert; marked: boolean }) {
  const card = useRef<HTMLLIElement>(null)
  useEffect(() => {
    if (marked) card.current?.scrollIntoView?.({ block: 'center' }) // (jsdom has no scrollIntoView)
  }, [marked])
  const dispatch = useAppDispatch()
  const [answerAlert, { isLoading }] = useAnswerAlertMutation()
  const [asking, setAsking] = useState<CustomerResponse | null>(null)
  const [refusal, setRefusal] = useState<string | null>(null)
  const status = STATUS_TEXT[alert.status]
  const resolved = alert.status === 'CONFIRMED_FRAUD' || alert.status === 'FALSE_POSITIVE'
  const canAnswer = waitsForCustomer(alert)
  // The customer's view has no amount: their transfers of that bank day show which one it was.
  const day = bankToday(new Date(alert.createdAt))

  async function send(response: CustomerResponse) {
    setAsking(null)
    try {
      await answerAlert({ id: alert.id, response }).unwrap()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      // Already answered (another tab, another device) or resolved meanwhile: the server's words,
      // under this alert. The list is fetched again and shows what the bank has.
      if (error.status === 409) setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Paper
      component="li"
      ref={card}
      variant="outlined"
      aria-label={`Alert of ${formatDateTime(alert.createdAt)}`}
      aria-current={marked || undefined}
      sx={{ p: 2, ...(marked && { borderColor: 'primary.main', boxShadow: (theme) => `0 0 0 1px ${theme.palette.primary.main}` }) }}
    >
      <Stack direction="row" spacing={1} sx={{ alignItems: 'center', justifyContent: 'space-between', flexWrap: 'wrap', mb: 1 }}>
        <Typography component="h2" variant="h6">
          Transfer of {formatDateTime(alert.createdAt)}
        </Typography>
        <Chip label={status?.label ?? alert.status} color={status?.color ?? 'default'} size="small" variant="outlined" />
      </Stack>
      <Typography variant="body2" color="text.secondary">
        Reference:{' '}
        <Box component="span" sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>
          {alert.transferReference}
        </Box>
      </Typography>
      <Link component={RouterLink} to={`/transfers?from=${day}&to=${day}`} variant="body2">
        See my transfers of that day
      </Link>

      {refusal && (
        <Alert severity="warning" sx={{ mt: 2 }}>
          {refusal}
        </Alert>
      )}
      {alert.customerResponse && <Typography sx={{ mt: 2 }}>{ANSWER_TEXT[alert.customerResponse]}</Typography>}
      {resolved && alert.resolvedAt && (
        <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
          Decided on {formatDateTime(alert.resolvedAt)}.
        </Typography>
      )}

      {canAnswer && (
        <Box sx={{ mt: 2 }}>
          <Typography sx={{ fontWeight: 600 }} gutterBottom>
            Was this you?
          </Typography>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
            <Button variant="contained" onClick={() => setAsking('CONFIRMED_BY_CUSTOMER')} disabled={isLoading}>
              Yes, it was me
            </Button>
            <Button variant="outlined" color="error" onClick={() => setAsking('DENIED_BY_CUSTOMER')} disabled={isLoading}>
              No, it wasn't me
            </Button>
          </Stack>
        </Box>
      )}

      {/* An answer is final, so it is confirmed first. "No" freezes the account (§9). */}
      <Dialog open={asking !== null} onClose={() => setAsking(null)} aria-labelledby={`answer-${alert.id}`}>
        <DialogTitle id={`answer-${alert.id}`}>{asking === 'DENIED_BY_CUSTOMER' ? 'This transfer was not you?' : 'This transfer was you?'}</DialogTitle>
        <DialogContent>
          <DialogContentText>
            {asking === 'DENIED_BY_CUSTOMER'
              ? 'The bank will freeze your account at once, so no more money can leave it, and check what happened. You cannot change this answer.'
              : 'Thank you: the bank still finishes its own check. You cannot change this answer.'}
          </DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setAsking(null)}>Back</Button>
          <Button variant="contained" color={asking === 'DENIED_BY_CUSTOMER' ? 'error' : 'primary'} onClick={() => asking && send(asking)}>
            {asking === 'DENIED_BY_CUSTOMER' ? 'Freeze my account' : 'Yes, it was me'}
          </Button>
        </DialogActions>
      </Dialog>
    </Paper>
  )
}
