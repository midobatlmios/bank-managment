import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import type { ReactNode } from 'react'
import { Link as RouterLink } from 'react-router'
import type { AccountLookup } from '../features/accounts/accountsApi'
import type { Transfer } from '../features/transfers/transfersApi'
import { formatDateTime, formatMoney } from '../format/format'

export type Outcome =
  | { kind: 'answered'; transfer: Transfer; destination: AccountLookup } // 201 or 202
  | { kind: 'refused'; code: string; message: string } // 422, or 409 ACCOUNT_BUSY
  | { kind: 'unknown' } // no answer or 5xx, even after the automatic retries

// Each 422 in plain words. No money moved for any of them (§8.5 step 7).
// TRANSFER_REJECTED says nothing about why: explaining fraud rules helps people get around them.
const REFUSALS: Record<string, string> = {
  TRANSFER_REJECTED: 'The bank did not send this transfer. If you think this is a mistake, please contact the bank.',
  INSUFFICIENT_FUNDS: 'There is not enough money on the account, even with its overdraft.',
  DAILY_LIMIT_EXCEEDED: "This would go over the account's daily transfer limit. Try a smaller amount, or tomorrow.",
  PER_TRANSFER_LIMIT_EXCEEDED: 'This is more than the account allows in one transfer.',
  ACCOUNT_FROZEN: 'This account is frozen and cannot send money right now. Please contact the bank.',
  ACCOUNT_CLOSED: 'This account is closed.',
  ACCOUNT_BUSY: 'The account was busy with another payment. Nothing was sent; you can try again.',
}

export function TransferOutcome({ outcome, fromAccountId, currency, onChange, onNew }: { outcome: Outcome; fromAccountId: number; currency: string; onChange: () => void; onNew: () => void }) {
  const statement = (
    <Button component={RouterLink} to={`/accounts/${fromAccountId}`}>
      See the statement
    </Button>
  )
  const home = (
    <Button component={RouterLink} to="/">
      My accounts
    </Button>
  )

  if (outcome.kind === 'unknown') {
    return (
      <Result title="No answer from the bank" severity="warning">
        <Typography gutterBottom>
          We could not confirm whether the transfer was sent. Check the statement before sending it again, so it is not sent twice.
        </Typography>
        <Stack direction="row" spacing={1}>
          {statement}
          <Button onClick={onChange}>Back to the transfer</Button>
        </Stack>
      </Result>
    )
  }

  if (outcome.kind === 'refused') {
    return (
      <Result title="Not sent" severity="error">
        <Typography gutterBottom>{REFUSALS[outcome.code] ?? outcome.message}</Typography>
        {outcome.code !== 'ACCOUNT_BUSY' && (
          <Typography variant="body2" color="text.secondary" gutterBottom>
            No money left your account.
          </Typography>
        )}
        <Stack direction="row" spacing={1}>
          <Button variant="contained" onClick={onChange}>
            {outcome.code === 'ACCOUNT_BUSY' ? 'Try again' : 'Change the transfer'}
          </Button>
          {home}
        </Stack>
      </Result>
    )
  }

  const { transfer, destination } = outcome
  const what = (
    <Typography gutterBottom>
      <strong>{formatMoney(transfer.amount, transfer.currency || currency)}</strong> to <strong>{destination.ownerDisplayName}</strong>
    </Typography>
  )
  const reference = (
    <Typography variant="body2" color="text.secondary" gutterBottom>
      Reference: <span style={{ fontFamily: 'monospace' }}>{transfer.reference}</span>
    </Typography>
  )

  if (transfer.status === 'ON_HOLD') {
    return (
      <Result title="Waiting for a check" severity="info">
        {what}
        <Typography gutterBottom>
          {transfer.holdReason === 'FRAUD_UNAVAILABLE'
            ? 'Our security check is not available right now. The money has not left your account yet; the transfer is checked again shortly.'
            : 'The bank checks this transfer before sending it. The money has not left your account yet.'}
          {transfer.holdExpiresAt && ` A decision comes by ${formatDateTime(transfer.holdExpiresAt)}.`} You will get a notification.
        </Typography>
        {reference}
        <Stack direction="row" spacing={1}>
          {home}
          <Button onClick={onNew}>Send another</Button>
        </Stack>
      </Result>
    )
  }

  return (
    <Result title="Sent" severity="success">
      {what}
      {reference}
      <Stack direction="row" spacing={1}>
        {statement}
        <Button onClick={onNew}>Send another</Button>
      </Stack>
    </Result>
  )
}

function Result({ title, severity, children }: { title: string; severity: 'success' | 'info' | 'warning' | 'error'; children: ReactNode }) {
  return (
    <Paper variant="outlined" component="section" aria-label="Result" sx={{ p: { xs: 2, sm: 3 }, maxWidth: 560 }}>
      <Alert severity={severity} sx={{ mb: 2 }}>
        <Typography component="h2" variant="h6">
          {title}
        </Typography>
      </Alert>
      {children}
    </Paper>
  )
}
