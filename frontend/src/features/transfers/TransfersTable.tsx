import Box from '@mui/material/Box'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import TableCell from '@mui/material/TableCell'
import TableRow from '@mui/material/TableRow'
import type { SxProps, Theme } from '@mui/material/styles'
import { Link as RouterLink } from 'react-router'
import { formatAccountNumber, formatDateTime, formatMoney } from '../../format/format'
import { ResponsiveTable, type Column } from '../../ui/ResponsiveTable'
import type { Account } from '../accounts/accountsApi'
import { STATUS_COLORS, STATUS_LABELS } from './transferText'
import type { Transfer } from './transfersApi'

const COLUMNS: Column[] = [{ label: 'Date' }, { label: 'Description' }, { label: 'From account' }, { label: 'Amount', align: 'right' }, { label: 'Status' }]

interface Props {
  label: string
  transfers: Transfer[]
  /** The customer's accounts, for the number behind fromAccountId; undefined while loading. */
  accounts: Account[] | undefined
  sx?: SxProps<Theme>
}

// The customer's transfers as a table, each linked to its details: the whole list (/transfers)
// and the latest five on the home page (task 7B.9) are the same rows.
export function TransfersTable({ label, transfers, accounts, sx }: Props) {
  return (
    <ResponsiveTable label={label} columns={COLUMNS} sx={sx}>
      {transfers.map((transfer) => (
        <Row key={transfer.id} transfer={transfer} accountNumber={accounts?.find((a) => a.id === transfer.fromAccountId)?.accountNumber} />
      ))}
    </ResponsiveTable>
  )
}

function Row({ transfer, accountNumber }: { transfer: Transfer; accountNumber: string | undefined }) {
  return (
    <TableRow>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDateTime(transfer.createdAt)}</TableCell>
      <TableCell>
        {/* The link to the details: a real link, so it opens in a new tab and works with the keyboard. */}
        <Link component={RouterLink} to={`/transfers/${transfer.id}`}>
          {transfer.description || 'Transfer'}
        </Link>
      </TableCell>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>
        <Box component="span" sx={{ fontFamily: 'monospace' }}>
          {accountNumber ? formatAccountNumber(accountNumber) : `#${transfer.fromAccountId}`}
        </Box>
      </TableCell>
      <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
        {formatMoney(transfer.amount, transfer.currency)}
      </TableCell>
      <TableCell>
        <Chip label={STATUS_LABELS[transfer.status] ?? transfer.status} color={STATUS_COLORS[transfer.status] ?? 'default'} size="small" variant="outlined" />
      </TableCell>
    </TableRow>
  )
}
