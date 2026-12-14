import Alert from '@mui/material/Alert'
import Link from '@mui/material/Link'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { AccountCell } from '../features/accounts/AccountCell'
import { useSearchAlertsQuery } from '../features/fraud/alertsApi'
import { useSearchTransfersQuery } from '../features/transfers/transfersApi'
import { formatDateTime, formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const HELD_PAGE_SIZE = 20

const HOLD_REASON: Record<string, string> = {
  FRAUD_REVIEW: 'Fraud review',
  FRAUD_UNAVAILABLE: 'Fraud check unavailable (re-checked by itself)',
}

// /back-office/held-transfers (task 7.26): transfers ON_HOLD, newest first (DESIGN §8.5). The
// money has not left the account. A FRAUD_REVIEW hold ends when its alert is resolved, so each
// row links to its alert; a FRAUD_UNAVAILABLE hold has none (the ledger asks fraud again by
// itself). Either way it expires after 48 h.
//
// The ledger doesn't know alert ids, and fraud has no "alert by transfer" search, so the page
// matches them itself from the unresolved alerts (OPEN and INVESTIGATING, up to 100 each): a
// held transfer's alert is always unresolved, since resolving it ends the hold.
export function HeldTransfersPage() {
  const [params, setParams] = useSearchParams()
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useSearchTransfersQuery({ status: 'ON_HOLD', page: page - 1, size: HELD_PAGE_SIZE })
  const open = useSearchAlertsQuery({ status: 'OPEN', page: 0, size: 100 })
  const investigating = useSearchAlertsQuery({ status: 'INVESTIGATING', page: 0, size: 100 })
  const alertFor = (reference: string) =>
    [...(open.data?.content ?? []), ...(investigating.data?.content ?? [])].find((a) => a.transferReference === reference)

  return (
    <>
      <PageHeader
        title="Held transfers"
        help="Transfers waiting for a fraud decision. No money has left the account yet. Resolving the alert sends or refuses the transfer."
      />

      {isError && (
        <Alert severity="info" role="status">
          The held transfers could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Loading the held transfers" />}
      {data && data.totalElements === 0 && <EmptyState text="No transfer is on hold." hint="Transfers the fraud checks stop show here until their alert is resolved." />}
      {data && data.totalElements > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.totalElements === 1 ? '1 transfer on hold' : `${data.totalElements} transfers on hold`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Transfers on hold">
              <TableHead>
                <TableRow>
                  <TableCell>Held since</TableCell>
                  <TableCell>Expires</TableCell>
                  <TableCell align="right">Amount</TableCell>
                  <TableCell>From</TableCell>
                  <TableCell>Reason</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((transfer) => {
                  const alert = alertFor(transfer.reference)
                  return (
                    <TableRow key={transfer.id}>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(transfer.createdAt)}</TableCell>
                      <TableCell sx={{ whiteSpace: 'nowrap' }}>{transfer.holdExpiresAt ? formatDateTime(transfer.holdExpiresAt) : '—'}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {formatMoney(transfer.amount, transfer.currency)}
                      </TableCell>
                      <TableCell>
                        <AccountCell accountId={transfer.fromAccountId} />
                      </TableCell>
                      <TableCell>{transfer.holdReason ? (HOLD_REASON[transfer.holdReason] ?? transfer.holdReason) : '—'}</TableCell>
                      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                        {alert ? (
                          <Link component={RouterLink} to={`/back-office/alerts/${alert.id}`}>
                            Alert #{alert.id}
                          </Link>
                        ) : (
                          <Link component={RouterLink} to={`/transfers/${transfer.id}`}>
                            Transfer #{transfer.id}
                          </Link>
                        )}
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          </TableContainer>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((q) => (p === 1 ? q.delete('page') : q.set('page', String(p)), q))}
              aria-label="Held transfer pages"
            />
          )}
        </>
      )}
    </>
  )
}
