import Typography from '@mui/material/Typography'
import type { MenuItem } from '../menu'

// Stands in for a back-office screen that a later task builds. The menu entry and its role
// gate exist already (7.21), so the task that builds the screen only swaps this page out.
export function NotBuiltPage({ item }: { item: MenuItem }) {
  return (
    <>
      <Typography variant="h1" gutterBottom>
        {item.label}
      </Typography>
      <Typography>This screen is not built yet{item.task ? ` (task ${item.task})` : ''}.</Typography>
    </>
  )
}
