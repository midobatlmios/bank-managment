import Alert from '@mui/material/Alert'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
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
import { Link as RouterLink, useSearchParams } from 'react-router'
import { useSearchAlertsQuery } from '../features/fraud/alertsApi'
import { ALERT_STATUSES, ALERT_STATUS_TEXT, ruleName, SEVERITIES, SEVERITY_COLORS, severityWord } from '../features/fraud/alertText'
import { formatDateTime } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const STAFF_ALERTS_PAGE_SIZE = 20

// /back-office/alerts (task 7.26): every fraud alert, newest first, for staff (DESIGN §9).
// Status and severity filters and the page live in the address, like the other lists, so a
// link or the Back button brings the same view back. Open → the details, where staff assign
// (admin) and resolve.
export function StaffAlertsPage() {
  const [params, setParams] = useSearchParams()
  const status = ALERT_STATUSES.find((s) => s === params.get('status'))
  const severity = SEVERITIES.find((s) => s === params.get('severity'))
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useSearchAlertsQuery({ status, severity, page: page - 1, size: STAFF_ALERTS_PAGE_SIZE })

  // A new filter starts again from page 1.
  function setFilter(name: 'status' | 'severity', value: string) {
    setParams((p) => {
      if (value) p.set(name, value)
      else p.delete(name)
      p.delete('page')
      return p
    })
  }

  return (
    <>
      <PageHeader title="Fraud alerts" help="Transfers the fraud rules found unusual. Take one, look at it, and decide." />
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ mb: 2 }}>
        <TextField select label="Status" value={status ?? ''} onChange={(e) => setFilter('status', e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">Any status</MenuItem>
          {ALERT_STATUSES.map((s) => (
            <MenuItem key={s} value={s}>
              {ALERT_STATUS_TEXT[s].label}
            </MenuItem>
          ))}
        </TextField>
        <TextField select label="Severity" value={severity ?? ''} onChange={(e) => setFilter('severity', e.target.value)} sx={{ minWidth: 200 }}>
          <MenuItem value="">Any severity</MenuItem>
          {SEVERITIES.map((s) => (
            <MenuItem key={s} value={s}>
              {severityWord(s)}
            </MenuItem>
          ))}
        </TextField>
      </Stack>

      {isError && (
        <Alert severity="info" role="status">
          The alerts could not be loaded.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Loading the alerts" />}
      {data && data.totalElements === 0 && <EmptyState text="No alert matches these filters." hint="Change the status or severity to see others." />}
      {data && data.totalElements > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.totalElements === 1 ? '1 alert' : `${data.totalElements} alerts`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Fraud alerts">
              <TableHead>
                <TableRow>
                  <TableCell>Raised</TableCell>
                  <TableCell>Severity</TableCell>
                  <TableCell align="right">Score</TableCell>
                  <TableCell>Why</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell />
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((alert) => (
                  <TableRow key={alert.id}>
                    <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(alert.createdAt)}</TableCell>
                    <TableCell>
                      <Chip label={severityWord(alert.severity)} size="small" color={SEVERITY_COLORS[alert.severity]} />
                    </TableCell>
                    <TableCell align="right">{alert.riskScore}</TableCell>
                    <TableCell>{alert.triggeredRules.map(ruleName).join(', ')}</TableCell>
                    <TableCell>
                      <Chip label={ALERT_STATUS_TEXT[alert.status].label} size="small" variant="outlined" color={ALERT_STATUS_TEXT[alert.status].color} />
                    </TableCell>
                    <TableCell align="right">
                      <Link component={RouterLink} to={`/back-office/alerts/${alert.id}`} aria-label={`Open alert ${alert.id}`}>
                        Open
                      </Link>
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
              aria-label="Alert pages"
            />
          )}
        </>
      )}
    </>
  )
}

