import Box from '@mui/material/Box'
import Skeleton from '@mui/material/Skeleton'
import Stack from '@mui/material/Stack'

export interface LoadingStateProps {
  /** What is loading, for screen readers and tests: "Loading your alerts". */
  label: string
  /** How many grey rows: about as many as the answer will fill. */
  rows?: number
  /** The height of one row: 56 for a list or table row, 120 for a card. */
  rowHeight?: number
  /** One short grey line inside text (a number still being counted), instead of rows. */
  inline?: boolean
}

// The one way a page shows "loading" (task 7B.3): grey shapes where the content will be, so
// the page keeps its shape and nothing jumps when the answer arrives. No spinners. The route
// test (pages.test.tsx) checks that no page shows a spinner while it waits.
export function LoadingState({ label, rows = 3, rowHeight = 56, inline = false }: LoadingStateProps) {
  if (inline) {
    return <Skeleton variant="text" width={96} sx={{ display: 'inline-block' }} role="progressbar" aria-label={label} className="LoadingState-root" />
  }
  return (
    <Box role="progressbar" aria-label={label} aria-busy="true" className="LoadingState-root">
      <Stack spacing={1.5}>
        {Array.from({ length: rows }, (_, i) => (
          <Skeleton key={i} variant="rounded" height={rowHeight} />
        ))}
      </Stack>
    </Box>
  )
}
