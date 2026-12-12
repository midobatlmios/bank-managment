import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import CircularProgress from '@mui/material/CircularProgress'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { useEffect, useState } from 'react'
import { useSearchParams } from 'react-router'
import { KycReviewDialog } from '../features/users/KycReviewDialog'
import { useSearchUsersQuery } from '../features/users/usersApi'
import { formatDateTime } from '../format/format'

export const KYC_PAGE_SIZE = 20

// /back-office/kyc (task 7.22): customers whose identity check is still PENDING, oldest first,
// like a queue at a counter: whoever signed up first waits longest. Review opens the details
// and the decision in a dialog; after a decision the list is fetched again, so the customer
// leaves the queue. The page number is in the address, like the other lists.
export function KycQueuePage() {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const [reviewing, setReviewing] = useState<number | null>(null)
  const { data, isFetching, isError } = useSearchUsersQuery({
    role: 'CUSTOMER',
    kycStatus: 'PENDING',
    sortBy: 'createdAt',
    direction: 'ASC',
    page: page - 1,
    size: KYC_PAGE_SIZE,
  })

  // A page past the end (the last customer of the last page was just decided): the last page.
  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (lastPage === 1 ? p.delete('page') : p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  return (
    <>
      <Typography variant="h1" gutterBottom>
        KYC queue
      </Typography>
      <Typography color="text.secondary" sx={{ mb: 2 }}>
        New customers waiting for their identity check, oldest first. Until they are verified they cannot open an account.
      </Typography>

      {isError && (
        <Alert severity="info" role="status">
          The queue could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <CircularProgress aria-label="Loading the queue" />}
      {data && data.totalElements === 0 && <Typography>No customer is waiting. The queue is empty.</Typography>}
      {data && data.totalElements > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.totalElements === 1 ? '1 customer waiting' : `${data.totalElements} customers waiting`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Customers waiting for KYC">
              <TableHead>
                <TableRow>
                  <TableCell>Signed up</TableCell>
                  <TableCell>Name</TableCell>
                  <TableCell>Email</TableCell>
                  <TableCell>Phone</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((user) => (
                  <TableRow key={user.id}>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(user.createdAt)}</TableCell>
                    <TableCell>
                      {user.firstName} {user.lastName}
                    </TableCell>
                    <TableCell sx={{ wordBreak: 'break-all' }}>{user.email}</TableCell>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{user.phone}</TableCell>
                    <TableCell align="right">
                      <Button size="small" variant="outlined" onClick={() => setReviewing(user.id)} aria-label={`Review ${user.firstName} ${user.lastName}`}>
                        Review
                      </Button>
                    </TableCell>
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
              onChange={(_, p) => setParams((q) => (p === 1 ? q.delete('page') : q.set('page', String(p)), q))}
              aria-label="Queue pages"
            />
          )}
        </>
      )}

      {reviewing !== null && <KycReviewDialog userId={reviewing} onClose={() => setReviewing(null)} />}
    </>
  )
}
