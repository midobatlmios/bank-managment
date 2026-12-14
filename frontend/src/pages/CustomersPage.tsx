import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import Pagination from '@mui/material/Pagination'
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
import { useEffect, useState, type FormEvent } from 'react'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { KYC_TEXT } from '../features/users/userText'
import { useSearchUsersQuery } from '../features/users/usersApi'
import { formatDate } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const CUSTOMERS_PAGE_SIZE = 20
// UserSearchRequest: query 2 to 100 characters, or none at all.
const QUERY_MIN = 2
const QUERY_MAX = 100

// /back-office/customers (task 7.23): find a customer by part of their email, name or phone
// (the server looks inside all four). No text: every customer, newest first. The text and the
// page are in the address, so Back from a customer's page comes back to the same results.
export function CustomersPage() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useSearchUsersQuery({
    query: q || undefined,
    role: 'CUSTOMER',
    sortBy: 'createdAt',
    direction: 'DESC',
    page: page - 1,
    size: CUSTOMERS_PAGE_SIZE,
  })

  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (lastPage === 1 ? p.delete('page') : p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  return (
    <>
      <PageHeader title="Customers" help="Find a customer by name, email or phone to see their details and accounts." />
      {/* The search runs on Search (or Enter), not on every key. key={q}: when the address
          changes (Back, a link), the box shows that search again. */}
      <SearchForm key={q} initial={q} who="customer" onSearch={(text) => setParams(text ? { q: text } : {})} />

      {isError && (
        <Alert severity="info" role="status">
          The search could not be done.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Searching" />}
      {data && data.totalElements === 0 && (
        <EmptyState text={q ? `No customer matches "${q}".` : 'No customers yet.'} hint={q ? 'Check the spelling, or search by email or phone instead.' : undefined} />
      )}
      {data && data.totalElements > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.totalElements === 1 ? '1 customer' : `${data.totalElements} customers`}
            {q && ` matching "${q}"`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Customers found">
              <TableHead>
                <TableRow>
                  <TableCell>Name</TableCell>
                  <TableCell>Email</TableCell>
                  <TableCell>Phone</TableCell>
                  <TableCell>KYC</TableCell>
                  <TableCell>Signed up</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((user) => (
                  <TableRow key={user.id}>
                    <TableCell>
                      <Link component={RouterLink} to={`/back-office/customers/${user.id}`}>
                        {user.firstName} {user.lastName}
                      </Link>
                      {user.status !== 'ACTIVE' && <Chip label={user.status === 'LOCKED' ? 'Locked' : 'Disabled'} size="small" color="warning" variant="outlined" sx={{ ml: 1 }} />}
                    </TableCell>
                    <TableCell sx={{ wordBreak: 'break-all' }}>{user.email}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{user.phone}</TableCell>
                    <TableCell>{KYC_TEXT[user.kycStatus]}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(user.createdAt)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((x) => (p === 1 ? x.delete('page') : x.set('page', String(p)), x))}
              aria-label="Result pages"
            />
          )}
        </>
      )}
    </>
  )
}

/** The search box of a list of people (customers here, all users on /back-office/users). */
export function SearchForm({ initial, who, onSearch }: { initial: string; who: string; onSearch: (text: string) => void }) {
  const [text, setText] = useState(initial)
  const [problem, setProblem] = useState<string | null>(null)

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    const trimmed = text.trim()
    // The server's rule, checked first so a one-letter search is not a 400.
    if (trimmed.length > 0 && trimmed.length < QUERY_MIN) {
      setProblem(`Type at least ${QUERY_MIN} characters, or nothing to see every ${who}.`)
      return
    }
    setProblem(null)
    onSearch(trimmed)
  }

  return (
    <Box component="form" role="search" aria-label={`Find a ${who}`} onSubmit={onSubmit} noValidate sx={{ mb: 2, maxWidth: 640 }}>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ alignItems: { sm: 'flex-start' } }}>
        <TextField
          label="Email, name or phone"
          value={text}
          onChange={(e) => setText(e.target.value)}
          slotProps={{ htmlInput: { maxLength: QUERY_MAX } }}
          error={!!problem}
          helperText={problem ?? ' '}
          size="small"
          fullWidth
        />
        <Button type="submit" variant="contained">
          Search
        </Button>
      </Stack>
    </Box>
  )
}
