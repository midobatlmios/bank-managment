import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogContentText from '@mui/material/DialogContentText'
import DialogTitle from '@mui/material/DialogTitle'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { useState, type ReactNode } from 'react'
import { Navigate, useParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { useGetMyAccountsQuery } from '../features/accounts/accountsApi'
import { FAILURE_TEXT, holdExplanation, STATUS_COLORS, STATUS_LABELS } from '../features/transfers/transferText'
import { useCancelTransferMutation, useGetTransferByReferenceQuery, useGetTransferQuery, type Transfer } from '../features/transfers/transfersApi'
import { formatAccountNumber, formatDateTime, formatMoney } from '../format/format'
import { NotFoundPage } from './NotFoundPage'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'

// One transfer: its status and why, and (for its owner, while it is on hold) a Cancel button.
export function TransferDetailsPage() {
  const param = useParams().transferId ?? ''
  const transferId = Number(param)
  // Notifications and emails sent before task 7B.12 link to /transfers/<reference>.
  if (REFERENCE.test(param)) {
    return <Navigate to={`/transfers/ref/${param}`} replace />
  }
  if (!Number.isInteger(transferId) || transferId <= 0) {
    return <NotFoundPage />
  }
  // The key: another id starts the page again, so neither the previous transfer's data nor what
  // was typed for it stays on screen (SwitchingRecords.test.tsx).
  return <Details key={transferId} transferId={transferId} />
}

// A transfer's reference is a UUID.
const REFERENCE = /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i

/**
 * /transfers/ref/:reference, the link in a transfer notification (task 7B.12, DESIGN §10): finds
 * the transfer and goes on to its own page. `replace`, so Back returns to the notifications.
 */
export function TransferReferenceLink() {
  const { reference = '' } = useParams()
  const { currentData: transfer, error } = useGetTransferByReferenceQuery(reference)
  if (transfer) {
    return <Navigate to={`/transfers/${transfer.id}`} replace />
  }
  // Unknown, or someone else's: the server says 404 for both.
  if (error && toApiError(error as Parameters<typeof toApiError>[0]).status === 404) {
    return <NotFoundPage />
  }
  return (
    <>
      <PageHeader title="Transfer" back={{ to: '/transfers', label: 'My transfers' }} />
      {error ? (
        <Alert severity="info" role="status">
          This transfer could not be loaded.
        </Alert>
      ) : (
        <LoadingState label="Loading the transfer" rows={1} rowHeight={240} />
      )}
    </>
  )
}

function Details({ transferId }: { transferId: number }) {
  const { data: transfer, isLoading, isError } = useGetTransferQuery(transferId)
  return (
    <>
      <PageHeader title="Transfer" back={{ to: '/transfers', label: 'My transfers' }} />
      {isLoading && <LoadingState label="Loading the transfer" rows={1} rowHeight={240} />}
      {isError && !transfer && (
        <Alert severity="info" role="status">
          This transfer could not be loaded.
        </Alert>
      )}
      {transfer && <TransferCard transfer={transfer} />}
    </>
  )
}

function TransferCard({ transfer }: { transfer: Transfer }) {
  const role = useAppSelector((state) => state.auth.user?.role)
  // Staff can open a transfer too (GET is owner or staff); only customers get the account list.
  const { data: accounts } = useGetMyAccountsQuery(undefined, { skip: role !== 'CUSTOMER' })
  const from = accounts?.find((a) => a.id === transfer.fromAccountId)
  const failure = transfer.failureCode ? (FAILURE_TEXT[transfer.failureCode] ?? null) : null
  // Kept here, not in the cancel block: that block disappears when the hold ends.
  const [notOnHold, setNotOnHold] = useState(false)

  return (
    <Paper variant="outlined" component="section" aria-label="Transfer details" sx={{ p: { xs: 2, sm: 3 }, maxWidth: 640 }}>
      <Stack direction="row" spacing={2} sx={{ alignItems: 'center', mb: 2, flexWrap: 'wrap' }}>
        <Typography variant="h5" component="p">
          {formatMoney(transfer.amount, transfer.currency)}
        </Typography>
        <Chip label={STATUS_LABELS[transfer.status] ?? transfer.status} color={STATUS_COLORS[transfer.status] ?? 'default'} aria-label={`Status: ${STATUS_LABELS[transfer.status] ?? transfer.status}`} />
      </Stack>

      {notOnHold && (
        <Alert severity="warning" sx={{ mb: 2 }}>
          This transfer is no longer on hold, so it could not be cancelled. Its current status is shown here.
        </Alert>
      )}
      {transfer.status === 'ON_HOLD' && (
        <Alert severity="info" sx={{ mb: 2 }}>
          {holdExplanation(transfer)}
        </Alert>
      )}
      {transfer.failureCode && (
        <Alert severity={transfer.status === 'CANCELLED' ? 'info' : 'warning'} sx={{ mb: 2 }}>
          {failure ?? 'This transfer was not sent.'} No money left your account.
        </Alert>
      )}

      <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: { sm: 'max-content 1fr' }, columnGap: 3, rowGap: 1, m: 0, '& dd': { m: 0 }, '& dt': { color: 'text.secondary' } }}>
        <Field label="Description">{transfer.description || '—'}</Field>
        <Field label="From account">
          <Box component="span" sx={{ fontFamily: 'monospace' }}>
            {from ? formatAccountNumber(from.accountNumber) : `#${transfer.fromAccountId}`}
          </Box>
        </Field>
        <Field label="Created">{formatDateTime(transfer.createdAt)}</Field>
        {transfer.completedAt && <Field label="Sent">{formatDateTime(transfer.completedAt)}</Field>}
        {transfer.failureCode && (
          <Field label="Code">
            <Box component="span" sx={{ fontFamily: 'monospace' }}>
              {transfer.failureCode}
            </Box>
          </Field>
        )}
        <Field label="Reference">
          <Box component="span" sx={{ fontFamily: 'monospace', wordBreak: 'break-all' }}>
            {transfer.reference}
          </Box>
        </Field>
      </Box>

      {/* The server allows a cancel only by the owner, a customer (§8.3): staff resolve holds
          through the fraud workflow instead. */}
      {transfer.status === 'ON_HOLD' && role === 'CUSTOMER' && <CancelHold transferId={transfer.id} onNotOnHold={() => setNotOnHold(true)} />}
    </Paper>
  )
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <>
      <Typography component="dt" variant="body2">
        {label}
      </Typography>
      <Typography component="dd" variant="body2">
        {children}
      </Typography>
    </>
  )
}

// Cancelling can't be undone, so it is asked twice: the button, then a confirmation.
function CancelHold({ transferId, onNotOnHold }: { transferId: number; onNotOnHold: () => void }) {
  const dispatch = useAppDispatch()
  const [cancelTransfer, { isLoading }] = useCancelTransferMutation()
  const [confirming, setConfirming] = useState(false)

  async function onConfirm() {
    setConfirming(false)
    try {
      // On success the cancelled transfer replaces this one in the cache: the page redraws
      // as CANCELLED and this button disappears.
      await cancelTransfer(transferId).unwrap()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      // The hold ended meanwhile (released, refused, or its 48 h ran out). The page fetches the
      // transfer again and shows how it ended; say why the cancel didn't happen.
      if (error.code === 'INVALID_STATE') onNotOnHold()
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Box sx={{ mt: 3 }}>
      <Button variant="outlined" color="error" onClick={() => setConfirming(true)} disabled={isLoading}>
        {isLoading ? 'Cancelling…' : 'Cancel this transfer'}
      </Button>
      <Dialog open={confirming} onClose={() => setConfirming(false)} aria-labelledby="cancel-title">
        <DialogTitle id="cancel-title">Cancel this transfer?</DialogTitle>
        <DialogContent>
          <DialogContentText>The money stays in your account and the transfer will not be sent. This cannot be undone.</DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setConfirming(false)}>Keep it</Button>
          <Button color="error" variant="contained" onClick={onConfirm}>
            Cancel the transfer
          </Button>
        </DialogActions>
      </Dialog>
    </Box>
  )
}
