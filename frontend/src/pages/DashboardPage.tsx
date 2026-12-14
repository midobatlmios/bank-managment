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
import { formatAccountNumber, formatDate, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

// The customer's home: their accounts with balances, and a form to open a new one.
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
