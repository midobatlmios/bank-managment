import { zodResolver } from '@hookform/resolvers/zod'
import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import CircularProgress from '@mui/material/CircularProgress'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useMemo, useRef, useState } from 'react'
import { Controller, useForm, useWatch } from 'react-hook-form'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useGetMyAccountsQuery, useLookupAccountQuery, type Account, type AccountLookup } from '../features/accounts/accountsApi'
import { hasValidCheckKey, normalizeAccountNumber } from '../features/transfers/accountNumber'
import { transferSchema, type TransferFormInput, type TransferFormValues } from '../features/transfers/transferSchema'
import { useCreateTransferMutation } from '../features/transfers/transfersApi'
import { TransferOutcome, type Outcome } from './TransferOutcome'
import { formatAccountNumber, formatMoney } from '../format/format'

export const NOT_FOUND_MESSAGE = 'No active account has this number. Check it with the person you are paying.'

// Step one of a transfer: who, how much, from which account. The destination is looked up
// as soon as its number is complete and correct, so the customer sees whose account it is
// (masked name) before sending. "Review", then "Send"; the answer replaces the form.
export function TransferPage() {
  const { data: accounts, isLoading } = useGetMyAccountsQuery()
  const [params] = useSearchParams()

  if (isLoading) return <CircularProgress aria-label="Loading accounts" />
  // Money can only leave an ACTIVE account that isn't frozen (§8.5, re-checked by the server).
  const payable = (accounts ?? []).filter((a) => a.status === 'ACTIVE' && !a.frozen)
  return (
    <>
      <Link component={RouterLink} to="/" variant="body2">
        ← My accounts
      </Link>
      <Typography variant="h1" sx={{ mt: 1 }} gutterBottom>
        Send money
      </Typography>
      {payable.length === 0 ? (
        <Alert severity="info">You have no account that can send money right now.</Alert>
      ) : (
        <TransferForm accounts={payable} initialFrom={payable.some((a) => String(a.id) === params.get('from')) ? params.get('from')! : String(payable[0].id)} />
      )}
    </>
  )
}

function TransferForm({ accounts, initialFrom }: { accounts: Account[]; initialFrom: string }) {
  const schema = useMemo(() => transferSchema(accounts), [accounts])
  const dispatch = useAppDispatch()
  const { register, control, handleSubmit, setError, formState, reset, getValues } = useForm<TransferFormInput, unknown, TransferFormValues>({
    resolver: zodResolver(schema),
    defaultValues: { fromAccountId: initialFrom, toAccountNumber: '', amount: '', description: '' },
  })
  const { errors } = formState
  const [review, setReview] = useState<{ values: TransferFormValues; destination: AccountLookup; inputs: string } | null>(null)

  // useWatch: the current values, re-rendering only this form when they change.
  const [fromAccountId, toAccountNumber, amount, description] = useWatch({ control, name: ['fromAccountId', 'toAccountNumber', 'amount', 'description'] })

  // The summary belongs to the inputs it was made from: any change after "Review" hides it.
  const inputs = JSON.stringify([fromAccountId, toAccountNumber, amount, description])
  const currentReview = review?.inputs === inputs ? review : null

  const from = accounts.find((a) => String(a.id) === fromAccountId)
  const typedNumber = normalizeAccountNumber(toAccountNumber)
  const lookupNumber = hasValidCheckKey(typedNumber) ? typedNumber : null
  const lookup = useLookupAccountQuery(lookupNumber ?? '', { skip: lookupNumber === null })
  const lookupError = lookup.error ? toApiError(lookup.error as Parameters<typeof toApiError>[0]) : null
  const destination = lookupNumber !== null && lookup.currentData ? lookup.currentData : null

  const [createTransfer] = useCreateTransferMutation()
  const [sending, setSending] = useState(false)
  // A ref, not only state: a double-click can deliver the second click before React has drawn
  // the disabled button. The ref is set at once, so the second click finds it and does nothing.
  const sendingNow = useRef(false)
  const [outcome, setOutcome] = useState<Outcome | null>(null)

  async function onSend() {
    if (sendingNow.current || !currentReview) return
    sendingNow.current = true
    setSending(true)
    const { values, destination: to } = currentReview
    // §15: a new key for each press of Send. The same key is only reused by the automatic
    // retries inside createTransfer (no answer, 5xx), so a lost answer never sends twice.
    const idempotencyKey = crypto.randomUUID()
    try {
      const transfer = await createTransfer({
        request: { fromAccountId: Number(values.fromAccountId), toAccountNumber: values.toAccountNumber, amount: values.amount, description: values.description },
        idempotencyKey,
      }).unwrap()
      setOutcome({ kind: 'answered', transfer, destination: to })
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 422 || error.code === 'ACCOUNT_BUSY') {
        setOutcome({ kind: 'refused', code: error.code, message: error.message })
      } else if (error.status === null || error.status >= 500) {
        setOutcome({ kind: 'unknown' }) // tried 3 times with the same key, still no answer
      } else if (error.status === 404) {
        setError('toAccountNumber', { type: 'server', message: NOT_FOUND_MESSAGE }, { shouldFocus: true })
      } else {
        reportError(dispatch, thrown, { setError, fields: ['fromAccountId', 'toAccountNumber', 'amount', 'description'] })
      }
    } finally {
      sendingNow.current = false
      setSending(false)
    }
  }

  if (outcome) {
    const fromAccount = accounts.find((a) => String(a.id) === getValues('fromAccountId'))
    return (
      <TransferOutcome
        outcome={outcome}
        fromAccountId={Number(getValues('fromAccountId'))}
        currency={fromAccount?.currency ?? 'MAD'}
        onChange={() => setOutcome(null)}
        onNew={() => {
          reset()
          setOutcome(null)
        }}
      />
    )
  }

  function onSubmit(values: TransferFormValues) {
    if (!destination) {
      // Only reached when the lookup said no (or hasn't answered): the button waits for it.
      setError('toAccountNumber', { type: 'lookup', message: lookupError?.status === 404 ? NOT_FOUND_MESSAGE : 'Check this account number first.' })
      return
    }
    setReview({ values, destination, inputs })
  }

  return (
    <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ alignItems: 'flex-start' }}>
      <Paper component="form" variant="outlined" aria-label="Transfer" noValidate onSubmit={handleSubmit(onSubmit)} sx={{ p: { xs: 2, sm: 3 }, flex: 1, width: '100%', maxWidth: 560 }}>
        <Stack spacing={2}>
          <Controller
            name="fromAccountId"
            control={control}
            render={({ field }) => (
              <TextField select label="From" {...field} error={!!errors.fromAccountId} helperText={errors.fromAccountId?.message}>
                {accounts.map((a) => (
                  <MenuItem key={a.id} value={String(a.id)}>
                    {formatAccountNumber(a.accountNumber)} · {formatMoney(a.balance, a.currency)}
                  </MenuItem>
                ))}
              </TextField>
            )}
          />
          <Box>
            <TextField
              label="To account number"
              {...register('toAccountNumber')}
              fullWidth
              autoComplete="off"
              slotProps={{ htmlInput: { inputMode: 'numeric' } }}
              error={!!errors.toAccountNumber || lookupError?.status === 404 || lookupError?.status === 400}
              helperText={errors.toAccountNumber?.message ?? '24 digits; spaces are fine.'}
            />
            <LookupResult number={lookupNumber} fetching={lookup.isFetching} destination={destination} error={lookupError} />
          </Box>
          <TextField
            label="Amount"
            {...register('amount')}
            autoComplete="off"
            slotProps={{ htmlInput: { inputMode: 'decimal' } }}
            error={!!errors.amount}
            helperText={errors.amount?.message ?? (from ? `In ${from.currency}, e.g. 250.50` : undefined)}
          />
          <TextField label="Description (optional)" {...register('description')} error={!!errors.description} helperText={errors.description?.message ?? 'Shown to the person you pay. At most 140 characters.'} />
          <Button type="submit" variant="contained" disabled={lookup.isFetching}>
            Review the transfer
          </Button>
        </Stack>
      </Paper>
      <Stack spacing={2} sx={{ width: { xs: '100%', md: 320 } }}>
        {from && <Limits account={from} />}
        {currentReview && <Review review={currentReview} from={accounts.find((a) => String(a.id) === currentReview.values.fromAccountId)!} sending={sending} onSend={onSend} />}
      </Stack>
    </Stack>
  )
}

function LookupResult({ number, fetching, destination, error }: { number: string | null; fetching: boolean; destination: AccountLookup | null; error: ReturnType<typeof toApiError> | null }) {
  if (number === null) return null
  if (fetching) {
    return (
      <Typography variant="body2" color="text.secondary" role="status" sx={{ mt: 1 }}>
        Checking the account…
      </Typography>
    )
  }
  if (destination) {
    return (
      <Alert severity="success" role="status" sx={{ mt: 1 }}>
        Account of <strong>{destination.ownerDisplayName}</strong> ({destination.currency})
      </Alert>
    )
  }
  if (error?.status === 404) {
    return (
      <Alert severity="warning" role="status" sx={{ mt: 1 }}>
        {NOT_FOUND_MESSAGE}
      </Alert>
    )
  }
  if (error?.status === 400) {
    return (
      <Alert severity="warning" role="status" sx={{ mt: 1 }}>
        This is not an account number of this bank.
      </Alert>
    )
  }
  return null // 429, 5xx, no answer: the snackbar already says what happened
}

// The account's own rules, from the API. Only the per-transfer limit is checked here; money
// available and today's total are sums, which the server works out when you send (§8.5).
function Limits({ account }: { account: Account }) {
  const money = (n: number) => formatMoney(n, account.currency)
  return (
    <Paper variant="outlined" sx={{ p: 2 }} aria-label="Limits of this account" component="section">
      <Typography variant="h6" component="h2" gutterBottom>
        Limits of this account
      </Typography>
      <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'auto 1fr', columnGap: 2, rowGap: 0.5, m: 0 }}>
        <Fact label="Balance" value={money(account.balance)} />
        <Fact label="Overdraft allowed" value={money(account.overdraftLimit)} />
        <Fact label="Per transfer" value={money(account.perTransferLimit)} />
        <Fact label="Per day" value={money(account.dailyTransferLimit)} />
      </Box>
      <Typography variant="body2" color="text.secondary" sx={{ mt: 1 }}>
        The bank checks the money available and today&apos;s total when you send.
      </Typography>
    </Paper>
  )
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <>
      <Typography component="dt" variant="body2" color="text.secondary">
        {label}
      </Typography>
      <Typography component="dd" variant="body2" sx={{ m: 0, textAlign: 'right' }}>
        {value}
      </Typography>
    </>
  )
}

function Review({ review, from, sending, onSend }: { review: { values: TransferFormValues; destination: AccountLookup }; from: Account; sending: boolean; onSend: () => void }) {
  const { values, destination } = review
  return (
    <Paper variant="outlined" sx={{ p: 2 }} aria-label="Review" component="section">
      <Typography variant="h6" component="h2" gutterBottom>
        Check before sending
      </Typography>
      <Typography>
        {/* The typed amount as typed (a string), shown with the account's currency. */}
        <strong>{formatMoney(values.amount, from.currency)}</strong> to <strong>{destination.ownerDisplayName}</strong>
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }}>
        {formatAccountNumber(destination.accountNumber)}
      </Typography>
      {values.description && <Typography variant="body2">“{values.description}”</Typography>}
      <Button variant="contained" onClick={onSend} disabled={sending} sx={{ mt: 2 }} fullWidth>
        {sending ? 'Sending…' : 'Send'}
      </Button>
    </Paper>
  )
}
