import Paper from '@mui/material/Paper'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import type { SxProps, Theme } from '@mui/material/styles'
import type { ReactNode } from 'react'

export interface Column {
  /** The header text; on a phone it is written again before each value. '' for a column of buttons. */
  label: string
  align?: 'left' | 'right' | 'center'
}

interface Props {
  /** The table's name for screen readers and tests ("Transfers"). */
  label?: string
  columns: Column[]
  /** The body rows: the page's own <TableRow>s, one <TableCell> per column, in this order. */
  children: ReactNode
  sx?: SxProps<Theme>
}

// One table for every list in the app (task 7B.5). On a screen 600 px or wider it is a normal
// table. Narrower (a phone), the same rows are drawn as cards, one per row, each value under
// its column's name, so nothing is cut off and the page never scrolls sideways.
//
// Why CSS and not a second layout in React: the pages keep writing their rows once, as table
// rows, and the switch costs nothing at run time. The column names come from `columns`, so the
// card can write "Amount" before the amount: CSS reads them as the n-th cell's label.
export function ResponsiveTable({ label, columns, children, sx }: Props) {
  return (
    <TableContainer component={Paper} variant="outlined" className="ResponsiveTable-root" sx={[(theme) => phoneCards(theme, columns), ...(Array.isArray(sx) ? sx : [sx])]}>
      <Table size="small" aria-label={label}>
        <TableHead>
          <TableRow>
            {columns.map((column, i) => (
              <TableCell key={i} align={column.align}>
                {column.label}
              </TableCell>
            ))}
          </TableRow>
        </TableHead>
        <TableBody>{children}</TableBody>
      </Table>
    </TableContainer>
  )
}

// The phone styles. `td:nth-of-type(n)::before` writes column n's name before its value.
function phoneCards(theme: Theme, columns: Column[]) {
  const labels = Object.fromEntries(
    columns.map((column, i) => [`& tbody td:nth-of-type(${i + 1})::before`, column.label ? { content: JSON.stringify(column.label) } : { display: 'none' }]),
  )
  return {
    [theme.breakpoints.down('sm')]: {
      // The outer box disappears: each row is its own card.
      border: 0,
      bgcolor: 'transparent',
      overflow: 'visible',
      '& table, & tbody, & tr, & td': { display: 'block', width: '100%' },
      '& thead': { display: 'none' },
      '& tbody tr': {
        bgcolor: 'background.paper',
        border: 1,
        borderColor: 'divider',
        borderRadius: 1,
        px: 2,
        py: 1,
        mb: 1.5,
      },
      '& tbody td': {
        display: 'flex',
        flexDirection: 'row', // MUI reverses right-aligned cells: the name must stay first
        flexWrap: 'wrap', // a long value (an account number) goes under its name
        justifyContent: 'space-between',
        alignItems: 'baseline',
        columnGap: 2,
        border: 0,
        px: 0,
        py: 0.5,
        textAlign: 'right',
        whiteSpace: 'normal',
        overflowWrap: 'anywhere',
      },
      '& tbody td::before': { color: 'text.secondary', fontWeight: 500, textAlign: 'left', mr: 'auto' },
      // A cell with no name (buttons): its content takes the whole line, on the left.
      ...labels,
      // A row of one wide cell (a fold-out detail, a message): no name, no card of its own.
      '& tbody td[colspan]': { display: 'block', textAlign: 'left' },
      '& tbody td[colspan]::before': { display: 'none' },
      '& tbody tr:has(> td[colspan])': { border: 0, bgcolor: 'transparent', p: 0, mt: -1.5 },
    },
  }
}
