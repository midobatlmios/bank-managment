import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { Link as RouterLink, useParams } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useOpenAccountForUserMutation, useSearchAccountsQuery } from '../features/accounts/accountsApi'
import { useGetProductsQuery, type Product } from '../features/products/productsApi'
import { KycReviewDialog } from '../features/users/KycReviewDialog'
import { UserDetails } from '../features/users/UserDetails'
import { useGetUserQuery, type StaffUser } from '../features/users/usersApi'
import { formatAccountNumber, formatDate, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

// /back-office/customers/:userId (task 7.23): one customer for staff. Their details (from
// auth-service), their accounts (from the ledger: two services, two calls), the KYC review
// while it is open, and "Open an account" for an employee. Staff KYC notifications link here
// (DESIGN §10, KYC_TO_REVIEW).
export function CustomerPage() {
  const userId = Number(useParams().userId)
  const valid = Number.isInteger(userId) && userId > 0
  const { data: user, isError, isFetching } = useGetUserQuery(userId, { skip: !valid })
  const [reviewing, setReviewing] = useState(false)

  const back = { to: '/back-office/customers', label: 'Customers' }
  if (!valid || isError) {
    return <PageHeader title="Customer not found" back={back} help="No user has this number." />
  }
  if (!user) {
    // The header first, with a plain title until the name has arrived: the page keeps its shape.
    return (
      <>
        <PageHeader title="Customer" back={back} />
        {isFetching && <LoadingState label="Loading the customer" rows={1} rowHeight={200} />}
      </>
    )
  }
  const name = `${user.firstName} ${user.lastName}`
  const isCustomer = user.role === 'CUSTOMER'

  return (
    <>
      <PageHeader title={name} back={back} />

      <Paper variant="outlined" component="section" aria-labelledby="details-title" sx={{ p: 2, mb: 3, maxWidth: 640 }}>
        <Typography id="details-title" variant="h6" component="h2" gutterBottom>
          Details
        </Typography>
        <UserDetails user={user} />
        {isCustomer && user.kycStatus !== 'VERIFIED' && (
          <Button variant="outlined" sx={{ mt: 2 }} onClick={() => setReviewing(true)}>
            Review KYC
          </Button>
        )}
      </Paper>

      {isCustomer ? <Accounts user={user} /> : <Typography>This is a staff member: staff have no accounts.</Typography>}

      {reviewing && <KycReviewDialog userId={user.id} onClose={() => setReviewing(false)} />}
    </>
  )
}

function Accounts({ user }: { user: StaffUser }) {
  const { data, isError } = useSearchAccountsQuery({ ownerUserId: user.id })
  const { data: products } = useGetProductsQuery()
  // Only an employee may open an account for someone (the API is EMPLOYEE, not ADMIN).
  const canOpen = useAppSelector((state) => state.auth.user?.role === 'EMPLOYEE')
  const productName = (code: string) => products?.find((p) => p.code === code)?.name ?? code

  return (
    <section aria-labelledby="accounts-title">
      <Typography id="accounts-title" variant="h6" component="h2" gutterBottom>
        Accounts
      </Typography>
      {isError && <Alert severity="info">The accounts could not be loaded.</Alert>}
      {!data && !isError && <LoadingState label="Loading the accounts" rows={2} />}
      {data && data.totalElements === 0 && (
        <Box sx={{ mb: 2 }}>
          <EmptyState text="No account yet." hint={canOpen ? 'Open one below.' : undefined} />
        </Box>
      )}
      {data && data.totalElements > 0 && (
        <TableContainer component={Paper} variant="outlined" sx={{ mb: 3, maxWidth: 900 }}>
          <Table size="small" aria-label={`Accounts of ${user.firstName} ${user.lastName}`}>
            <TableHead>
              <TableRow>
                <TableCell>Number</TableCell>
                <TableCell>Type</TableCell>
                <TableCell align="right">Balance</TableCell>
                <TableCell>Opened</TableCell>
                <TableCell />
              </TableRow>
            </TableHead>
            <TableBody>
              {data.content.map((account) => (
                <TableRow key={account.id}>
                  <TableCell sx={{ whiteSpace: 'nowrap', fontFamily: 'monospace' }}>
                    {/* The statement page serves staff too (the server lets owner or staff read it). */}
                    <Link component={RouterLink} to={`/accounts/${account.id}`}>
                      {formatAccountNumber(account.accountNumber)}
                    </Link>
                  </TableCell>
                  <TableCell>{productName(account.productCode)}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    {formatMoney(account.balance, account.currency)}
                  </TableCell>
                  <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(account.openedAt)}</TableCell>
                  <TableCell>
                    {account.status === 'CLOSED' && <Chip label="Closed" size="small" />}
                    {account.frozen && <Chip label="Frozen" size="small" color="warning" variant="outlined" />}
                    {/* The cash desk is EMPLOYEE only (7.24), like opening an account. */}
                    {canOpen && account.status === 'ACTIVE' && (
                      <Link component={RouterLink} to={`/back-office/cash?account=${account.accountNumber}`} variant="body2" sx={{ ml: 1 }}>
                        Cash desk
                      </Link>
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}
      {canOpen && <OpenAccountForUser user={user} products={products} />}
    </section>
  )
}

function OpenAccountForUser({ user, products }: { user: StaffUser; products: Product[] | undefined }) {
  const dispatch = useAppDispatch()
  const [openAccount, { isLoading }] = useOpenAccountForUserMutation()
  const offered = products?.filter((p) => p.active) ?? []
  const [chosen, setChosen] = useState('')
  const [refusal, setRefusal] = useState<string | null>(null)
  const productCode = chosen || offered[0]?.code || ''
  const name = `${user.firstName} ${user.lastName}`

  // The server checks these too (§8.4); saying it here saves a request that can only fail.
  if (user.kycStatus !== 'VERIFIED') {
    return <Alert severity="info" sx={{ maxWidth: 640 }}>An account can be opened once the customer's KYC is verified.</Alert>
  }
  if (user.status !== 'ACTIVE') {
    return <Alert severity="info" sx={{ maxWidth: 640 }}>This customer's login is {user.status === 'LOCKED' ? 'locked' : 'disabled'}: no new account for now.</Alert>
  }
  if (offered.length === 0) {
    return null
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    setRefusal(null)
    try {
      const account = await openAccount({ userId: user.id, productCode }).unwrap()
      dispatch(showSnackbar({ message: `Account ${formatAccountNumber(account.accountNumber)} opened for ${name}.`, severity: 'success' }))
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      // 409: the product's limit reached, or no longer offered. 403 KYC_NOT_VERIFIED: the KYC
      // changed since this page was loaded. Both are the bank's "no": the server's words here.
      if (error.status === 409 || error.code === 'KYC_NOT_VERIFIED') setRefusal(error.message)
      else reportError(dispatch, thrown)
    }
  }

  return (
    <Paper variant="outlined" component="form" aria-label="Open an account for this customer" onSubmit={onSubmit} sx={{ p: 2, maxWidth: 480 }}>
      <Typography variant="h6" component="h3" gutterBottom>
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
