import Box from '@mui/material/Box'
import Skeleton from '@mui/material/Skeleton'
import Stack from '@mui/material/Stack'

// Shown while a page's code is downloading (task 7B.2): each page is its own file, fetched
// the first time it is opened. Grey shapes of a title and a few rows, instead of a blank
// area or a lone spinner, so the screen keeps its shape. One for every page.
export function PageSkeleton() {
  return (
    <Box role="progressbar" aria-label="Loading page" aria-busy="true">
      <Skeleton variant="text" width="40%" sx={{ fontSize: '1.75rem', mb: 2 }} />
      <Stack spacing={1.5}>
        <Skeleton variant="rounded" height={56} />
        <Skeleton variant="rounded" height={56} />
        <Skeleton variant="rounded" height={56} />
      </Stack>
    </Box>
  )
}
