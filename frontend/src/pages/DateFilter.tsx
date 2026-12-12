import Button from '@mui/material/Button'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import { useState, type FormEvent } from 'react'

// The dates being typed stay here until "Show" is pressed, so the list isn't fetched again
// at every keystroke. Give it key={`${from}|${to}`}: it then starts afresh when the address changes.
// Used by the statement (7.12) and the transfer list (7.16).
export function DateFilter({ from, to, onApply }: { from: string; to: string; onApply: (from: string, to: string) => void }) {
  const [draftFrom, setDraftFrom] = useState(from)
  const [draftTo, setDraftTo] = useState(to)
  const wrongOrder = draftFrom !== '' && draftTo !== '' && draftFrom > draftTo // YYYY-MM-DD sorts like dates

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    if (!wrongOrder) onApply(draftFrom, draftTo)
  }

  return (
    <Stack component="form" aria-label="Filter by date" onSubmit={onSubmit} direction={{ xs: 'column', sm: 'row' }} spacing={2} sx={{ my: 2, alignItems: { sm: 'flex-start' } }}>
      <TextField type="date" label="From" value={draftFrom} onChange={(e) => setDraftFrom(e.target.value)} size="small" slotProps={{ inputLabel: { shrink: true } }} />
      <TextField
        type="date"
        label="To"
        value={draftTo}
        onChange={(e) => setDraftTo(e.target.value)}
        size="small"
        error={wrongOrder}
        helperText={wrongOrder ? 'Must be on or after "From".' : undefined}
        slotProps={{ inputLabel: { shrink: true } }}
      />
      <Button type="submit" variant="contained" disabled={wrongOrder}>
        Show
      </Button>
      {(from || to) && <Button onClick={() => onApply('', '')}>Clear the dates</Button>}
    </Stack>
  )
}
