import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Card from '@mui/material/Card'
import CardActions from '@mui/material/CardActions'
import CardContent from '@mui/material/CardContent'
import Chip from '@mui/material/Chip'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { Link as RouterLink } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useGetMyAccountsQuery, useOpenAccountMutation, type Account } from '../features/accounts/accountsApi'
import { useGetProductsQuery, type Product } from '../features/products/productsApi'
import { useGetMyAlertsQuery, waitsForCustomer } from '../features/fraud/alertsApi'
import { TransfersTable } from '../features/transfers/TransfersTable'
import { useGetMyTransfersQuery } from '../features/transfers/transfersApi'
import { BalanceChart } from '../charts/BalanceChart'
import { MonthlyChart } from '../charts/MonthlyChart'
import { formatAccountNumber, formatDate, formatMoney, totalByCurrency } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

// The customer's home: a banner when the bank asks "Was this you?", the total of their accounts,
// each account with its balance over 90 days (task 7B.8), money in and out per month and the
// latest transfers (task 7B.9), and a form to open a new account.
export function DashboardPage() {
  const user = useAppSelector((state) => state.auth.user)
  const { data: accounts, isLoading, isError } = useGetMyAccountsQuery()
  const { data: products } = useGetProductsQuery()
  const productName = (code: string) => products?.find((p) => p.code === code)?.name ?? code

  return (
    <>
      <PageHeader
        title="My accounts"
        action={
          <>
            <Button component={RouterLink} to="/transfers">
              My transfers
            </Button>
            <Button component={RouterLink} to="/alerts">
              Security alerts
            </Button>
          </>
        }
      />
      <WaitingAlertsBanner />
      {isLoading && <LoadingState label="Loading accounts" rows={2} rowHeight={120} />}
      {isError && (
        <Alert severity="info" role="status">
          Your accounts could not be loaded.
        </Alert>
      )}
      {accounts && accounts.length === 0 && (
        <Box sx={{ mb: 3 }}>
          <EmptyState text="You have no accounts yet." hint={user?.kycStatus === 'VERIFIED' ? 'Open your first one below.' : undefined} />
        </Box>
      )}
      {accounts && accounts.length > 0 && <Total accounts={accounts} />}
      {accounts && accounts.length > 0 && (
        <Box
          component="ul"
          aria-label="My accounts"
          sx={{ listStyle: 'none', p: 0, m: 0, mb: 3, display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: 'repeat(2, 1fr)' } }}
        >
          {accounts.map((account) => (
            <Box component="li" key={account.id}>
              <AccountCard account={account} productName={productName(account.productCode)} />
            </Box>
          ))}
        </Box>
      )}
      {/* Without an account there is nothing to show: no money moved, no transfer sent. */}
      {accounts && accounts.length > 0 && (
        <>
          <MonthlyActivity accounts={accounts} productName={productName} />
          <LatestTransfers accounts={accounts} />
        </>
      )}
      {user?.kycStatus === 'VERIFIED' ? (
        <OpenAccountForm products={products} />
      ) : (
        // The server refuses anyway (403 KYC_NOT_VERIFIED); this only explains why there is
        // no form. The status comes from the last login or reload.
        <Alert severity="info">You can open an account once a bank employee has confirmed your identity.</Alert>
      )}
    </>
  )
}

// How many alerts the banner looks at: the API's largest page, newest first. A customer has a
// handful (9 at most in the demo data), so one call sees them all.
const ALERTS_TO_CHECK = 100

// "Was this you?" (task 7B.9): an answer may stop a thief, so it comes before everything else.
// Asked again each time the home page opens, not taken from the cache: the bank raises an alert
// by itself, a moment after a transfer, and nothing in this browser announces it.
function WaitingAlertsBanner() {
  const { data } = useGetMyAlertsQuery({ page: 0, size: ALERTS_TO_CHECK }, { refetchOnMountOrArgChange: true })
  const waiting = data?.content.filter(waitsForCustomer).length ?? 0
  if (waiting === 0) return null
  return (
    <Alert
      severity="warning"
      sx={{ mb: 2, alignItems: 'center' }}
      action={
        <Button component={RouterLink} to="/alerts" color="inherit" size="small" sx={{ whiteSpace: 'nowrap' }}>
          Answer
        </Button>
      }
    >
      {waiting === 1 ? 'One of your transfers looked unusual. Was this you?' : `${waiting} of your transfers looked unusual. Were they you?`}
    </Alert>
  )
}

// One account at a time, never all of them added up: money moved between two accounts of the
// same customer would count as "in" and as "out", though nothing came in or left. The first
// open account to start with; a choice only when there is one to make.
function MonthlyActivity({ accounts, productName }: { accounts: Account[]; productName: (code: string) => string }) {
  const [chosen, setChosen] = useState<number | null>(null)
  const account = accounts.find((a) => a.id === chosen) ?? accounts.find((a) => a.status === 'ACTIVE') ?? accounts[0]
  return (
    <Box sx={{ mb: 3 }}>
      <MonthlyChart
        accountId={account.id}
        action={
          accounts.length > 1 && (
            <TextField select size="small" label="Account" value={account.id} onChange={(e) => setChosen(Number(e.target.value))} sx={{ minWidth: 220 }}>
              {accounts.map((a) => (
                <MenuItem key={a.id} value={a.id}>
                  {/* The last 4 digits tell two accounts of the same kind apart. */}
                  {productName(a.productCode)} …{a.accountNumber.slice(-4)}
                  {a.status === 'CLOSED' && ' (closed)'}
                </MenuItem>
              ))}
            </TextField>
          )
        }
      />
    </Box>
  )
}

const LATEST_TRANSFERS = 5

// The newest five, with their status. Asked again each time the page opens: the bank may have
// decided about a held transfer meanwhile.
function LatestTransfers({ accounts }: { accounts: Account[] }) {
  const { data, isError } = useGetMyTransfersQuery({ page: 0, size: LATEST_TRANSFERS }, { refetchOnMountOrArgChange: true })
  return (
    <Box component="section" aria-labelledby="latest-transfers" sx={{ mb: 3 }}>
      <Stack direction="row" spacing={2} sx={{ alignItems: 'center', justifyContent: 'space-between', mb: 1 }}>
        <Typography id="latest-transfers" variant="h6" component="h2">
          Latest transfers
        </Typography>
        {data && data.totalElements > LATEST_TRANSFERS && (
          <Button component={RouterLink} to="/transfers" size="small">
            See all {data.totalElements}
          </Button>
        )}
      </Stack>
      {data && data.content.length > 0 && <TransfersTable label="Latest transfers" transfers={data.content} accounts={accounts} />}
      {data && data.content.length === 0 && <EmptyState text="You have not sent any transfer yet." />}
      {!data && isError && (
        <Alert severity="info" role="status">
          Your latest transfers could not be loaded.
        </Alert>
      )}
      {!data && !isError && <LoadingState label="Loading your latest transfers" rows={LATEST_TRANSFERS} rowHeight={40} />}
    </Box>
  )
}

// The sum of the balances, added up exactly in cents (totalByCurrency), one line per currency
// should a customer ever hold more than one: MAD and euros don't add up.
function Total({ accounts }: { accounts: Account[] }) {
  const totals = totalByCurrency(accounts.map((a) => ({ amount: a.balance, currency: a.currency })))
  const open = accounts.filter((a) => a.status === 'ACTIVE').length
  return (
    <Paper variant="outlined" component="section" aria-labelledby="total-title" sx={{ p: 2, mb: 2 }}>
      <Typography id="total-title" variant="subtitle2" component="h2" color="text.secondary">
        Total balance
      </Typography>
      {totals.map(({ currency, total }) => (
        <Typography key={currency} variant="h4" component="p" aria-label={`Total in ${currency}`}>
          {formatMoney(total, currency)}
        </Typography>
      ))}
      <Typography variant="body2" color="text.secondary">
        {open} open {open === 1 ? 'account' : 'accounts'}
      </Typography>
    </Paper>
  )
}

function AccountCard({ account, productName }: { account: Account; productName: string }) {
  const closed = account.status === 'CLOSED'
  return (
    <Card variant="outlined" sx={{ height: '100%', opacity: closed ? 0.7 : 1 }}>
      <CardContent>
        <Stack direction="row" spacing={1} sx={{ alignItems: 'center', mb: 0.5 }}>
          <Typography variant="h6" component="h2">
            {productName}
          </Typography>
          {closed && <Chip label="Closed" size="small" />}
          {account.frozen && <Chip label="Frozen" size="small" color="warning" />}
        </Stack>
        {/* Monospace: digits line up, easier to read out or compare. */}
        <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }} aria-label="Account number">
          {formatAccountNumber(account.accountNumber)}
        </Typography>
        <Typography variant="h5" component="p" sx={{ mt: 1.5 }} aria-label="Balance">
          {formatMoney(account.balance, account.currency)}
        </Typography>
        <Typography variant="body2" color="text.secondary">
          {closed && account.closedAt ? `Closed on ${formatDate(account.closedAt)}` : `Opened on ${formatDate(account.openedAt)}`}
        </Typography>
        {/* A closed account stays at 0.00: a flat line would say nothing. */}
        {!closed && (
          <Box sx={{ mt: 2 }}>
            <BalanceChart accountId={account.id} plain />
          </Box>
        )}
      </CardContent>
      <CardActions>
        <Button component={RouterLink} to={`/accounts/${account.id}`} size="small" aria-label={`Statement of ${productName} ${account.accountNumber}`}>
          Statement
        </Button>
        {account.status === 'ACTIVE' && !account.frozen && (
          <Button component={RouterLink} to={`/transfer?from=${account.id}`} size="small" aria-label={`Send money from ${productName} ${account.accountNumber}`}>
            Send money
          </Button>
        )}
      </CardActions>
    </Card>
  )
}

function OpenAccountForm({ products }: { products: Product[] | undefined }) {
  const dispatch = useAppDispatch()
  const [openAccount, { isLoading }] = useOpenAccountMutation()
  const offered = products?.filter((p) => p.active) ?? []
  const [chosen, setChosen] = useState('')
  const [refusal, setRefusal] = useState<string | null>(null)
  const productCode = chosen || offered[0]?.code || ''

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setRefusal(null)
    try {
      const account = await openAccount({ productCode }).unwrap()
      dispatch(showSnackbar({ message: `Account ${formatAccountNumber(account.accountNumber)} opened.`, severity: 'success' }))
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      // The bank's "no" belongs next to the button, in words for this screen.
      if (error.code === 'CONFLICT') {
        setRefusal('You cannot open another account of this kind (the limit is reached, or it is no longer offered).')
      } else if (error.code === 'KYC_NOT_VERIFIED') {
        setRefusal('Your identity is not confirmed yet, so the bank cannot open an account for you.')
      } else {
        reportError(dispatch, thrown)
      }
    }
  }

  if (offered.length === 0) {
    return null
  }
  return (
    <Paper variant="outlined" component="form" aria-label="Open an account" onSubmit={onSubmit} sx={{ p: 2, maxWidth: 480 }}>
      <Typography variant="h6" component="h2" gutterBottom>
        Open an account
      </Typography>
      <Stack spacing={2}>
        <TextField select label="Account type" value={productCode} onChange={(e) => setChosen(e.target.value)}>
          {offered.map((p) => (
            <MenuItem key={p.code} value={p.code}>
              {p.name}
            </MenuItem>
          ))}
        </TextField>
        {refusal && <Alert severity="warning">{refusal}</Alert>}
        <Button type="submit" variant="contained" disabled={isLoading || !productCode}>
          Open the account
        </Button>
      </Stack>
    </Paper>
  )
}
