import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { toApiError } from '../../api/errors'
import { reportError } from '../../api/reportError'
import { useAppDispatch, useAppSelector } from '../../app/hooks'
import { showSnackbar } from '../../app/snackbarSlice'
import { formatMoney } from '../../format/format'
import { AMOUNT_PATTERN, limitToCents, normalizeAmount, toCents } from '../transfers/amount'
import { useChangeLimitsMutation, useCloseAccountMutation, type Account } from './accountsApi'

type LimitName = 'dailyTransferLimit' | 'perTransferLimit' | 'overdraftLimit'
type Limits = Record<LimitName, string>

const LIMITS: { name: LimitName; label: string; hint: string }[] = [
  { name: 'perTransferLimit', label: 'Per transfer', hint: 'The most one transfer may send.' },
  { name: 'dailyTransferLimit', label: 'Per day', hint: 'The most all transfers of one day may send.' },
  { name: 'overdraftLimit', label: 'Overdraft', hint: 'How far below zero the balance may go.' },
]

// An account's limits and its closing, for staff (task 7.28, DESIGN §8.4). Who may do what is
// the API's: an ADMIN changes limits; the owner or an EMPLOYEE closes (an admin does not).
// Every member of staff sees the limits, because they explain why a transfer was refused.
export function AccountSettings({ account }: { account: Account }) {
  const role = useAppSelector((state) => state.auth.user?.role)
  const [editing, setEditing] = useState(false)
  const [closing, setClosing] = useState(false)
  const open = account.status === 'ACTIVE'

  return (
    <Paper variant="outlined" component="section" aria-labelledby="limits-title" sx={{ p: 2, my: 2, maxWidth: 720 }}>
      <Typography id="limits-title" variant="h6" component="h2" gutterBottom>
        Limits
      </Typography>
      {editing ? (
        <LimitsForm account={account} onDone={() => setEditing(false)} />
      ) : (
        <>
          <Stack component="dl" direction={{ xs: 'column', sm: 'row' }} spacing={{ xs: 1, sm: 4 }} sx={{ m: 0 }}>
            {LIMITS.map(({ name, label }) => (
              <div key={name}>
                <Typography component="dt" variant="body2" color="text.secondary">
                  {label}
                </Typography>
                <Typography component="dd" sx={{ m: 0 }}>
                  {formatMoney(account[name], account.currency)}
                </Typography>
              </div>
            ))}
          </Stack>
          <Stack direction="row" spacing={1} sx={{ mt: 2 }}>
            {role === 'ADMIN' && open && (
              <Button variant="outlined" size="small" onClick={() => setEditing(true)}>
                Change limits
              </Button>
            )}
            {role === 'EMPLOYEE' && open && (
              <Button variant="outlined" size="small" color="error" onClick={() => setClosing(true)}>
                Close account
              </Button>
            )}
          </Stack>
        </>
      )}
      {closing && <CloseDialog account={account} onClose={() => setClosing(false)} />}
    </Paper>
  )
}

/** The API's numbers ("8000" or 8000) as the box shows them: 2 decimals, no grouping. */
function asTyped(value: number): string {
  return value.toFixed(2)
}

function LimitsForm({ account, onDone }: { account: Account; onDone: () => void }) {
  const dispatch = useAppDispatch()
  const [changeLimits, { isLoading }] = useChangeLimitsMutation()
  const [values, setValues] = useState<Limits>({
    perTransferLimit: asTyped(account.perTransferLimit),
    dailyTransferLimit: asTyped(account.dailyTransferLimit),
    overdraftLimit: asTyped(account.overdraftLimit),
  })
  const [problems, setProblems] = useState<Partial<Limits>>({})

  // The server's rules (ChangeLimitsRequest), checked here first so a mistake is not a 400:
  // 0 or more, 2 decimals at most, and one transfer can't be more than a whole day.
  function check(): Limits | null {
    const found: Partial<Limits> = {}
    const clean = {} as Limits
    for (const { name } of LIMITS) {
      clean[name] = normalizeAmount(values[name])
      if (!AMOUNT_PATTERN.test(clean[name])) found[name] = 'A number of 0 or more, with at most 2 decimals.'
    }
    if (!found.perTransferLimit && !found.dailyTransferLimit && toCents(clean.perTransferLimit) > toCents(clean.dailyTransferLimit)) {
      found.perTransferLimit = 'One transfer can’t be more than the limit for a whole day.'
    }
    setProblems(found)
    return Object.keys(found).length === 0 ? clean : null
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    const limits = check()
    if (!limits) return
    try {
      await changeLimits({ accountId: account.id, ...limits }).unwrap()
      dispatch(showSnackbar({ message: 'Limits changed. They apply to the next transfer.', severity: 'success' }))
      onDone()
    } catch (thrown) {
      // A field error the browser missed lands under its box; the rest goes to the usual place.
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      const onFields = error.errors.filter((e) => LIMITS.some((l) => l.name === e.field))
      if (error.status === 400 && onFields.length > 0) {
        setProblems(Object.fromEntries(onFields.map((e) => [e.field, e.message])))
      } else {
        reportError(dispatch, thrown)
      }
    }
  }

  const typedOverdraft = normalizeAmount(values.overdraftLimit)
  const overdraftBelowBalance = AMOUNT_PATTERN.test(typedOverdraft) && limitToCents(account.balance) < -toCents(typedOverdraft)

  return (
    <form aria-label="Change the limits" onSubmit={onSubmit} noValidate>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        {LIMITS.map(({ name, label, hint }) => (
          <TextField
            key={name}
            label={label}
            value={values[name]}
            onChange={(e) => {
              setValues((v) => ({ ...v, [name]: e.target.value }))
              setProblems((p) => ({ ...p, [name]: undefined }))
            }}
            size="small"
            slotProps={{ htmlInput: { inputMode: 'decimal' } }}
            error={!!problems[name]}
            helperText={problems[name] ?? hint}
          />
        ))}
      </Stack>
      {/* Allowed (§8.4): the account simply can't send money until the balance is back above it. */}
      {overdraftBelowBalance && (
        <Alert severity="info" sx={{ mb: 2 }}>
          The balance is already below this overdraft: no money can go out until it recovers.
        </Alert>
      )}
      <Stack direction="row" spacing={1}>
        <Button type="submit" variant="contained" disabled={isLoading}>
          {isLoading ? 'Saving…' : 'Save limits'}
        </Button>
        <Button onClick={onDone} disabled={isLoading}>
          Cancel
        </Button>
      </Stack>
    </form>
  )
}

function CloseDialog({ account, onClose }: { account: Account; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [close, { isLoading }] = useCloseAccountMutation()
  const [refusal, setRefusal] = useState<string | null>(null)
  const notEmpty = account.balance !== 0

  async function onConfirm() {
    setRefusal(null)
    try {
      await close(account.id).unwrap()
      dispatch(showSnackbar({ message: 'Account closed.', severity: 'success' }))
      onClose()
    } catch (thrown) {
      // 409: not at 0, a held transfer, or a cash operation waiting. The server says which.
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.status === 409) setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Dialog open onClose={isLoading ? undefined : onClose} aria-labelledby="close-title" fullWidth maxWidth="xs">
      <DialogTitle id="close-title">Close this account?</DialogTitle>
      <DialogContent>
        <Typography gutterBottom>Closing is final: the account can’t send or receive money again. Its statement stays.</Typography>
        {notEmpty && (
          <Alert severity="warning" sx={{ mt: 1 }}>
            The balance is {formatMoney(account.balance, account.currency)}. Only an account at exactly 0 can be closed: the money must be withdrawn or sent first.
          </Alert>
        )}
        {refusal && (
          <Alert severity="error" sx={{ mt: 2 }}>
            {refusal}
          </Alert>
        )}
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={isLoading}>
          Cancel
        </Button>
        <Button variant="contained" color="error" onClick={onConfirm} disabled={isLoading || notEmpty}>
          {isLoading ? 'Closing…' : 'Close account'}
        </Button>
      </DialogActions>
    </Dialog>
  )
}
