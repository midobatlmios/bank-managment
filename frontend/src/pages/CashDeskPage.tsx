import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import FormControlLabel from '@mui/material/FormControlLabel'
import FormLabel from '@mui/material/FormLabel'
import Link from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Radio from '@mui/material/Radio'
import RadioGroup from '@mui/material/RadioGroup'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useRef, useState, type FormEvent } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { toApiError, type ApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import type { AccountSearchResult } from '../features/accounts/accountsApi'
import { useGetProductsQuery } from '../features/products/productsApi'
import { checkCashAmount, needsApproval } from '../features/cash/cashAmount'
import { useCreateCashOperationMutation, useFindAccountByNumberQuery, type CashOperation, type CashOperationType } from '../features/cash/cashApi'
import { hasValidCheckKey, normalizeAccountNumber } from '../features/transfers/accountNumber'
import { formatAccountNumber, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'

/** What the employee checked and confirmed: one operation, with its own Idempotency-Key. */
interface Reviewed {
  type: CashOperationType
  account: AccountSearchResult
  amount: string
  approval: boolean
  /** What the form held when it was made: any change after Review hides it. */
  inputs: string
  idempotencyKey: string
}

type Outcome =
  | { kind: 'answered'; operation: CashOperation }
  | { kind: 'refused'; message: string }
  /** Tried 3 times with the same key, still no answer: we don't know if the money moved. */
  | { kind: 'unknown' }

const VERB: Record<CashOperationType, string> = { DEPOSIT: 'Deposit', WITHDRAWAL: 'Withdrawal' }

// /back-office/cash (task 7.24): an employee takes cash in or pays it out at the counter
// (DESIGN §8.4 Cash desk). Account number → the page shows whose account it is → type and
// amount → Review → Confirm. 50,000 or more waits for a second person (Approvals, 7.25).
//
// The Idempotency-Key is made at Review, once per operation the employee means, and kept until
// that operation has an answer. So every send of it, the automatic retries and the employee's
// own "Try again" after no answer, carries the same key: the server posts it once and gives the
// stored answer to the others. Real cash is on the counter; counting it twice must be impossible.
//
// ?account=<number> fills the number in (the customer page links here).
export function CashDeskPage() {
  const dispatch = useAppDispatch()
  const [params] = useSearchParams()
  const [type, setType] = useState<CashOperationType>('DEPOSIT')
  const [number, setNumber] = useState(params.get('account') ?? '')
  const [amount, setAmount] = useState('')
  const [amountError, setAmountError] = useState<string | null>(null)
  const [reviewed, setReviewed] = useState<Reviewed | null>(null)
  const [outcome, setOutcome] = useState<Outcome | null>(null)

  const typed = normalizeAccountNumber(number)
  const wellFormed = hasValidCheckKey(typed)
  const lookup = useFindAccountByNumberQuery(typed, { skip: !wellFormed })
  const account = wellFormed && lookup.currentData !== undefined ? lookup.currentData : undefined

  const inputs = JSON.stringify([type, typed, amount])
  const review = reviewed?.inputs === inputs ? reviewed : null

  const [createCashOperation] = useCreateCashOperationMutation()
  const [sending, setSending] = useState(false)
  // A ref, not only state: a double-click can deliver the second click before React has drawn
  // the disabled button (same as the transfer form).
  const sendingNow = useRef(false)

  // The account can't take this operation: said here, and Review stays off.
  const blocked = account ? blockReason(account, type) : null

  function onReview(event: FormEvent) {
    event.preventDefault()
    const check = checkCashAmount(amount)
    setAmountError(check.ok ? null : check.message)
    if (!check.ok || !account || blocked) return
    setReviewed({ type, account, amount: check.amount, approval: needsApproval(check.cents), inputs, idempotencyKey: crypto.randomUUID() })
  }

  async function onConfirm(operation: Reviewed) {
    if (sendingNow.current) return
    sendingNow.current = true
    setSending(true)
    try {
      const answer = await createCashOperation({
        request: { type: operation.type, accountId: operation.account.id, amount: operation.amount },
        idempotencyKey: operation.idempotencyKey,
      }).unwrap()
      setOutcome({ kind: 'answered', operation: answer })
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (isRefusal(error)) {
        setOutcome({ kind: 'refused', message: error.message })
      } else if (error.status === null || error.status >= 500) {
        setOutcome({ kind: 'unknown' })
      } else {
        reportError(dispatch, thrown)
      }
    } finally {
      sendingNow.current = false
      setSending(false)
    }
  }

  function startOver() {
    setOutcome(null)
    setReviewed(null)
    setAmount('')
  }

  return (
    <>
      <PageHeader title="Cash desk" help="Deposits and withdrawals at the counter. 50,000 or more waits for a second person's approval." />

      {outcome && reviewed ? (
        <CashOutcome outcome={outcome} reviewed={reviewed} sending={sending} onRetry={() => onConfirm(reviewed)} onNew={startOver} />
      ) : (
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ alignItems: 'flex-start' }}>
          <Paper component="form" variant="outlined" aria-label="Cash operation" noValidate onSubmit={onReview} sx={{ p: { xs: 2, sm: 3 }, flex: 1, width: '100%', maxWidth: 560 }}>
            <Stack spacing={2}>
              <Box>
                <FormLabel id="cash-type">Operation</FormLabel>
                <RadioGroup row aria-labelledby="cash-type" value={type} onChange={(e) => setType(e.target.value as CashOperationType)}>
                  <FormControlLabel value="DEPOSIT" control={<Radio />} label="Deposit (cash in)" />
                  <FormControlLabel value="WITHDRAWAL" control={<Radio />} label="Withdrawal (cash out)" />
                </RadioGroup>
              </Box>
              <Box>
                <TextField
                  label="Account number"
                  value={number}
                  onChange={(e) => setNumber(e.target.value)}
                  fullWidth
                  autoComplete="off"
                  slotProps={{ htmlInput: { inputMode: 'numeric' } }}
                  error={typed.length === 24 && !wellFormed}
                  helperText={typed.length === 24 && !wellFormed ? 'This number has a typo: its check key does not match.' : '24 digits; spaces are fine.'}
                />
                {wellFormed && <AccountCard fetching={lookup.isFetching} account={account} failed={lookup.isError} blocked={blocked} />}
              </Box>
              <TextField
                label="Amount"
                value={amount}
                onChange={(e) => {
                  setAmount(e.target.value)
                  setAmountError(null)
                }}
                autoComplete="off"
                slotProps={{ htmlInput: { inputMode: 'decimal' } }}
                error={!!amountError}
                helperText={amountError ?? `In ${account?.currency ?? 'MAD'}, at most 1,000,000.00. From 50,000.00 a second person approves.`}
              />
              <Button type="submit" variant="contained" disabled={!account || !!blocked}>
                Review
              </Button>
            </Stack>
          </Paper>
          {review && <ReviewPanel review={review} sending={sending} onConfirm={() => onConfirm(review)} />}
        </Stack>
      )}
    </>
  )
}

// The server's "no" for this operation (§8.4): the employee reads it, nothing to fix in the form.
function isRefusal(error: ApiError) {
  return error.status === 422 || error.status === 404 || error.code === 'ACCOUNT_BUSY'
}

// The same rules the server checks (§8.4), said before anything is sent: a closed account takes
// nothing; a frozen one can receive money but not pay it out.
function blockReason(account: AccountSearchResult, type: CashOperationType): string | null {
  if (account.status === 'CLOSED') return 'This account is closed: no cash in or out.'
  if (account.frozen && type === 'WITHDRAWAL') return 'This account is frozen: deposits only.'
  return null
}

function AccountCard({ fetching, account, failed, blocked }: { fetching: boolean; account: AccountSearchResult | null | undefined; failed: boolean; blocked: string | null }) {
  if (fetching && !account) {
    return (
      <Typography variant="body2" color="text.secondary" role="status" sx={{ mt: 1 }}>
        Finding the account…
      </Typography>
    )
  }
  if (failed) return <Alert severity="info" sx={{ mt: 1 }}>The account could not be loaded.</Alert>
  if (account === null) return <Alert severity="warning" sx={{ mt: 1 }}>No account has this number.</Alert>
  if (!account) return null
  return <FoundAccount account={account} blocked={blocked} />
}

function FoundAccount({ account, blocked }: { account: AccountSearchResult; blocked: string | null }) {
  // The product's name, like the customer page ("Current account"); its code until it loads.
  const { data: products } = useGetProductsQuery()
  const productName = products?.find((p) => p.code === account.productCode)?.name ?? account.productCode
  return (
    <Paper variant="outlined" component="section" aria-label="Account" sx={{ mt: 1, p: 1.5 }}>
      <Stack direction="row" spacing={1} sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
        <Typography sx={{ fontWeight: 600 }}>{account.ownerDisplayName}</Typography>
        <Typography color="text.secondary">· {productName}</Typography>
        {account.status === 'CLOSED' && <Chip label="Closed" size="small" />}
        {account.frozen && <Chip label="Frozen" size="small" color="warning" variant="outlined" />}
      </Stack>
      <Typography variant="body2">Balance: {formatMoney(account.balance, account.currency)}</Typography>
      {blocked && <Alert severity="warning" sx={{ mt: 1 }}>{blocked}</Alert>}
    </Paper>
  )
}

function ReviewPanel({ review, sending, onConfirm }: { review: Reviewed; sending: boolean; onConfirm: () => void }) {
  const { type, account, amount, approval } = review
  return (
    <Paper variant="outlined" component="section" aria-label="Review" sx={{ p: 2, width: { xs: '100%', md: 340 } }}>
      <Typography variant="h6" component="h2" gutterBottom>
        Check before confirming
      </Typography>
      <Typography sx={{ fontSize: '1.4rem', fontWeight: 600 }}>{formatMoney(amount, account.currency)}</Typography>
      <Typography gutterBottom>
        {type === 'DEPOSIT' ? 'Cash in, to' : 'Cash out, from'} {account.ownerDisplayName}
        <br />
        <Box component="span" sx={{ fontFamily: 'monospace' }}>
          {formatAccountNumber(account.accountNumber)}
        </Box>
      </Typography>
      {approval && (
        <Alert severity="info" sx={{ mb: 2 }}>
          50,000 or more: a second employee or an admin must approve it. The money moves only then{type === 'WITHDRAWAL' ? ', so pay out the cash after the approval' : ''}.
        </Alert>
      )}
      <Button variant="contained" fullWidth onClick={onConfirm} disabled={sending}>
        {sending ? 'Sending…' : `Confirm ${VERB[type].toLowerCase()}`}
      </Button>
    </Paper>
  )
}

function CashOutcome({ outcome, reviewed, sending, onRetry, onNew }: { outcome: Outcome; reviewed: Reviewed; sending: boolean; onRetry: () => void; onNew: () => void }) {
  const { account, type } = reviewed
  const statement = (
    <Link component={RouterLink} to={`/accounts/${account.id}`}>
      Open the account's statement
    </Link>
  )
  const newButton = (
    <Button variant="contained" onClick={onNew}>
      New operation
    </Button>
  )
  const money = formatMoney(reviewed.amount, account.currency)
  const who = `${account.ownerDisplayName}, ${formatAccountNumber(account.accountNumber)}`

  if (outcome.kind === 'unknown') {
    return (
      <Stack spacing={2} sx={{ maxWidth: 640 }}>
        <Alert severity="warning">
          No answer from the bank: we don't know whether the {type === 'DEPOSIT' ? 'deposit' : 'withdrawal'} of {money} was recorded. Try again: it is sent with the same key, so it can never be recorded twice.
        </Alert>
        <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
          <Button variant="contained" onClick={onRetry} disabled={sending}>
            {sending ? 'Sending…' : 'Try again'}
          </Button>
          {statement}
        </Stack>
      </Stack>
    )
  }
  if (outcome.kind === 'refused') {
    return (
      <Stack spacing={2} sx={{ maxWidth: 640 }}>
        <Alert severity="error">
          {VERB[type]} of {money} refused: {outcome.message}
        </Alert>
        <Box>{newButton}</Box>
      </Stack>
    )
  }
  const { operation } = outcome
  return (
    <Stack spacing={2} sx={{ maxWidth: 640 }}>
      {operation.status === 'COMPLETED' ? (
        <Alert severity="success">
          {VERB[type]} of {formatMoney(operation.amount, operation.currency)} recorded for {who}.
        </Alert>
      ) : operation.status === 'PENDING_APPROVAL' ? (
        <Alert severity="info">
          {VERB[type]} of {formatMoney(operation.amount, operation.currency)} for {who} is waiting for a second person's approval. Nothing has moved yet.
        </Alert>
      ) : (
        <Alert severity="warning">
          {VERB[type]} of {formatMoney(operation.amount, operation.currency)}: {operation.status.toLowerCase().replace('_', ' ')}.
        </Alert>
      )}
      <Typography variant="body2" color="text.secondary">
        Reference {operation.reference}
      </Typography>
      <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
        {newButton}
        {statement}
      </Stack>
    </Stack>
  )
}
