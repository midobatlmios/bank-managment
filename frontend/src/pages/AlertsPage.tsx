import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import CircularProgress from '@mui/material/CircularProgress'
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
import { useEffect, useState } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useAnswerAlertMutation, useGetMyAlertsQuery, type AlertStatus, type CustomerAlert, type CustomerResponse } from '../features/fraud/alertsApi'
import { bankToday, formatDateTime } from '../format/format'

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
export function AlertsPage() {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useGetMyAlertsQuery({ page: page - 1, size: ALERTS_PAGE_SIZE })

  // A page past the end (an old link): go to the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  return (
    <>
      <Link component={RouterLink} to="/" variant="body2">
        ← My accounts
      </Link>
      <Typography variant="h1" sx={{ mt: 1 }} gutterBottom>
        Security alerts
      </Typography>
      <Typography color="text.secondary" sx={{ mb: 2, maxWidth: 640 }}>
        When one of your transfers looks unusual, the bank asks you here whether you made it.
      </Typography>

      {isError && (
        <Alert severity="info" role="status">
          Your alerts could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <CircularProgress aria-label="Loading your alerts" />}
      {data && data.totalElements === 0 && <Typography>No alerts. Nothing needs your attention.</Typography>}
      {data && data.totalElements > 0 && (
        <>
          <Stack component="ul" spacing={2} sx={{ listStyle: 'none', p: 0, m: 0, maxWidth: 640, opacity: isFetching ? 0.6 : 1 }}>
            {data.content.map((alert) => (
              <AlertCard key={alert.id} alert={alert} />
            ))}
          </Stack>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((q) => (p === 1 ? q.delete('page') : q.set('page', String(p)), q))}
              aria-label="Alert pages"
            />
          )}
        </>
      )}
    </>
  )
}

function AlertCard({ alert }: { alert: CustomerAlert }) {
  const dispatch = useAppDispatch()
  const [answerAlert, { isLoading }] = useAnswerAlertMutation()
  const [asking, setAsking] = useState<CustomerResponse | null>(null)
  const [refusal, setRefusal] = useState<string | null>(null)
  const status = STATUS_TEXT[alert.status]
  const resolved = alert.status === 'CONFIRMED_FRAUD' || alert.status === 'FALSE_POSITIVE'
  const canAnswer = alert.customerResponse === null && !resolved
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
    <Paper component="li" variant="outlined" aria-label={`Alert of ${formatDateTime(alert.createdAt)}`} sx={{ p: 2 }}>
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
