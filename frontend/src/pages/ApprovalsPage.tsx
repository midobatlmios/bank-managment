import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import CircularProgress from '@mui/material/CircularProgress'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { useRef, useState } from 'react'
import { Navigate, useParams, useSearchParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useGetAccountQuery } from '../features/accounts/accountsApi'
import { useDecideCashOperationMutation, useGetPendingCashOperationsQuery, type CashDecision, type CashOperation } from '../features/cash/cashApi'
import { formatAccountNumber, formatDateTime, formatMoney } from '../format/format'

/** A pending operation can be decided for 24 h after it was asked (DESIGN §8.4). */
const APPROVAL_WINDOW_MS = 24 * 60 * 60 * 1000

const TYPE_WORDS: Record<CashOperation['type'], string> = { DEPOSIT: 'Deposit', WITHDRAWAL: 'Withdrawal' }

// /back-office/approvals (task 7.25): cash operations of 50,000 or more wait here until a second
// person decides (the four-eyes rule, DESIGN §8.4). Oldest first: the one closest to its 24 h
// deadline is on top. The person who asked sees their own operation without buttons, because
// the server refuses them anyway (403): the second pair of eyes must be someone else's.
//
// Approve or Reject opens a dialog that says what will happen, and the decision is sent from
// there with its own Idempotency-Key (one per decision meant, reused by the retries and by
// "Try again"), like the cash desk. ?ref=<reference> marks one operation: the staff notification
// CASH_APPROVAL_NEEDED links to /back-office/cash/<reference>, which comes here.
export function ApprovalsPage() {
  const [params, setParams] = useSearchParams()
  const marked = params.get('ref')
  const me = useAppSelector((state) => state.auth.user)
  const { data, isFetching, isError } = useGetPendingCashOperationsQuery()
  const [deciding, setDeciding] = useState<{ operation: CashOperation; decision: CashDecision } | null>(null)

  return (
    <>
      <Typography variant="h1" gutterBottom>
        Approvals
      </Typography>
      <Typography color="text.secondary" sx={{ mb: 2 }}>
        Cash operations of 50,000 or more wait for a second person. No money moves until one is approved; after 24 hours it expires.
      </Typography>

      {isError && (
        <Alert severity="info" role="status">
          The list could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <CircularProgress aria-label="Loading the operations" />}
      {data && data.length === 0 && <Typography>Nothing is waiting for approval.</Typography>}
      {data && marked && !data.some((o) => o.reference === marked) && (
        <Alert severity="info" sx={{ mb: 2 }}>
          The operation from your notification is no longer waiting: someone decided it, or it expired.
        </Alert>
      )}
      {data && data.length > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.length === 1 ? '1 operation waiting' : `${data.length} operations waiting`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Cash operations waiting for approval">
              <TableHead>
                <TableRow>
                  <TableCell>Asked</TableCell>
                  <TableCell>Expires</TableCell>
                  <TableCell>Operation</TableCell>
                  <TableCell align="right">Amount</TableCell>
                  <TableCell>Account</TableCell>
                  <TableCell>Asked by</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {data.map((operation) => {
                  const mine = operation.requestedBy === me?.id
                  return (
                    <TableRow key={operation.id} selected={operation.reference === marked} aria-label={`Operation ${operation.reference}`}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(operation.createdAt)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(new Date(Date.parse(operation.createdAt) + APPROVAL_WINDOW_MS).toISOString())}</TableCell>
                      <TableCell>{TYPE_WORDS[operation.type]}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {formatMoney(operation.amount, operation.currency)}
                      </TableCell>
                      <TableCell>
                        <AccountCell accountId={operation.accountId} />
                      </TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{mine ? 'You' : `Staff #${operation.requestedBy}`}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {mine ? (
                          <Typography variant="body2" color="text.secondary">
                            A colleague decides
                          </Typography>
                        ) : (
                          <Stack direction="row" spacing={1} sx={{ justifyContent: 'flex-end' }}>
                            <Button size="small" variant="contained" onClick={() => setDeciding({ operation, decision: 'approve' })}>
                              Approve
                            </Button>
                            <Button size="small" variant="outlined" color="error" onClick={() => setDeciding({ operation, decision: 'reject' })}>
                              Reject
                            </Button>
                          </Stack>
                        )}
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </TableContainer>
        </>
      )}

      {deciding && (
        <DecisionDialog
          {...deciding}
          onClose={() => setDeciding(null)}
          // This user decided the marked one: the mark goes, or the page would say "someone decided it".
          onDecided={(reference) => reference === marked && setParams((p) => (p.delete('ref'), p), { replace: true })}
        />
      )}
    </>
  )
}

/** The account's number and masked owner, from the ledger (staff may read any account). */
function AccountCell({ accountId }: { accountId: number }) {
  const { data } = useGetAccountQuery(accountId)
  if (!data) return <>#{accountId}</>
  return (
    <>
      <span style={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{formatAccountNumber(data.accountNumber)}</span>
      <br />
      {data.ownerDisplayName}
    </>
  )
}

function DecisionDialog({ operation, decision, onClose, onDecided }: { operation: CashOperation; decision: CashDecision; onClose: () => void; onDecided: (reference: string) => void }) {
  const dispatch = useAppDispatch()
  const [decide] = useDecideCashOperationMutation()
  // Made once, when the dialog opens: this decision's key, for every send of it.
  const [idempotencyKey] = useState(() => crypto.randomUUID())
  const [sending, setSending] = useState(false)
  const sendingNow = useRef(false)
  const [problem, setProblem] = useState<{ message: string; canRetry: boolean } | null>(null)
  const { data: account } = useGetAccountQuery(operation.accountId)

  const money = formatMoney(operation.amount, operation.currency)
  const approve = decision === 'approve'
  const what = operation.type === 'DEPOSIT' ? `${money} paid in` : `${money} paid out`
  const whose = account ? ` (${account.ownerDisplayName}, ${formatAccountNumber(account.accountNumber)})` : ''

  async function onConfirm() {
    if (sendingNow.current) return
    sendingNow.current = true
    setSending(true)
    setProblem(null)
    try {
      const answer = await decide({ id: operation.id, decision, idempotencyKey }).unwrap()
      const done = answer.status === 'COMPLETED' ? `Approved: ${TYPE_WORDS[answer.type].toLowerCase()} of ${money} recorded.` : `Rejected: ${TYPE_WORDS[answer.type].toLowerCase()} of ${money}. No money moved.`
      dispatch(showSnackbar({ message: done, severity: 'success' }))
      onDecided(operation.reference)
      onClose()
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 409 || error.status === 422) {
        // 409: a colleague decided first, or the 24 h ran out. 422: the approval failed (e.g.
        // not enough money for a withdrawal) and the operation is now FAILED. The bank's words.
        setProblem({ message: error.message, canRetry: false })
      } else if (error.status === 403) {
        setProblem({ message: 'You asked for this operation: a colleague must decide it.', canRetry: false })
      } else if (error.status === null || error.status >= 500) {
        setProblem({ message: 'No answer from the bank: we don\'t know whether your decision was recorded. Try again: it is sent with the same key, so it counts once.', canRetry: true })
      } else {
        reportError(dispatch, thrown)
      }
    } finally {
      sendingNow.current = false
      setSending(false)
    }
  }

  const finalProblem = problem && !problem.canRetry
  return (
    <Dialog open onClose={sending ? undefined : onClose} aria-labelledby="decision-title" fullWidth maxWidth="xs">
      <DialogTitle id="decision-title">{approve ? 'Approve this operation?' : 'Reject this operation?'}</DialogTitle>
      <DialogContent>
        <Typography gutterBottom>
          {TYPE_WORDS[operation.type]}: {what}
          {whose}.
        </Typography>
        <Typography color="text.secondary">
          {approve
            ? `The money moves now${operation.type === 'WITHDRAWAL' ? ': the cash can be paid out after this' : ''}. This can't be undone here (only an admin's reversal).`
            : 'Nothing moves, and the operation is closed. The employee who asked will need to start again.'}
        </Typography>
        {problem && (
          <Alert severity={problem.canRetry ? 'warning' : 'error'} sx={{ mt: 2 }}>
            {problem.message}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={sending}>
          {finalProblem ? 'Close' : 'Cancel'}
        </Button>
        {!finalProblem && (
          <Button variant="contained" color={approve ? 'primary' : 'error'} onClick={onConfirm} disabled={sending}>
            {sending ? 'Sending…' : problem ? 'Try again' : approve ? 'Approve' : 'Reject'}
          </Button>
        )}
      </DialogActions>
    </Dialog>
  )
}

/** /back-office/cash/:reference, the staff notification's link (DESIGN §10): the list, with that one marked. */
export function CashOperationLink() {
  const { reference = '' } = useParams()
  return <Navigate to={`/back-office/approvals?ref=${encodeURIComponent(reference)}`} replace />
}
