import TableCell from '@mui/material/TableCell'
import TableRow from '@mui/material/TableRow'
import { ThemeProvider } from '@mui/material/styles'
import { render, screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { theme } from '../theme'
import { ResponsiveTable } from './ResponsiveTable'

// Task 7B.5: one table component for every list; on a phone (under 600 px) each row is a card
// with every value under its column's name. jsdom has no screen to apply the phone rules to,
// so the first tests read the CSS that is written for it; the live check is in the browser.

function renderTable() {
  return render(
    <ThemeProvider theme={theme}>
      <ResponsiveTable label="Transfers" columns={[{ label: 'Date' }, { label: 'Amount', align: 'right' }, { label: '' }]}>
        <TableRow>
          <TableCell>14 Dec 2026</TableCell>
          <TableCell align="right">MAD 500.00</TableCell>
          <TableCell>
            <button type="button">Open</button>
          </TableCell>
        </TableRow>
      </ResponsiveTable>
    </ThemeProvider>,
  )
}

// All the CSS rules on the page, as text (emotion writes them into <style> tags).
const css = () => [...document.querySelectorAll('style')].map((style) => style.textContent).join('\n')
// MUI's down('sm'): below 600 px.
const phoneRules = () => css().match(/@media \(max-width:599\.95px\)\{[^@]*/g)?.join('\n') ?? ''

describe('ResponsiveTable', () => {
  it('is a normal named table on a wide screen: the header comes from the columns', () => {
    renderTable()
    const table = screen.getByRole('table', { name: 'Transfers' })
    expect(within(table).getAllByRole('columnheader').map((th) => th.textContent)).toEqual(['Date', 'Amount', ''])
    expect(within(table).getByRole('cell', { name: 'MAD 500.00' })).toBeInTheDocument()
  })

  it('on a phone: rows become cards, the header is hidden, and each value gets its column name', () => {
    renderTable()
    const rules = phoneRules()
    expect(rules).toMatch(/thead\{display:none;\}/)
    // Name first, value after, also in a right-aligned column (MUI reverses those).
    expect(rules).toMatch(/tbody td\{[^}]*;flex-direction:row;/)
    expect(rules).toMatch(/tbody td:nth-of-type\(1\)::before\{content:"Date";\}/)
    expect(rules).toMatch(/tbody td:nth-of-type\(2\)::before\{content:"Amount";\}/)
    // The button column has no name: nothing written before it.
    expect(rules).toMatch(/tbody td:nth-of-type\(3\)::before\{display:none;\}/)
    // A one-cell row (a fold-out detail) gets no name either.
    expect(rules).toMatch(/tbody td\[colspan\]::before\{display:none;\}/)
  })
})

// Every list of the app uses it: no page builds a table of its own, which would not fold into
// cards and would make the page scroll sideways on a phone.
const pageSources = import.meta.glob('../pages/*.tsx', { query: '?raw', import: 'default', eager: true }) as Record<string, string>

describe('pages', () => {
  it.each(Object.entries(pageSources).filter(([path]) => !path.endsWith('.test.tsx')))('%s draws its tables with ResponsiveTable', (_path, source) => {
    expect(source).not.toMatch(/from '@mui\/material\/(Table|TableContainer|TableHead)'/)
  })
})
