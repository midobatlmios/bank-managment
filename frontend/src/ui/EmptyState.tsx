import InboxOutlined from '@mui/icons-material/InboxOutlined'
import Box from '@mui/material/Box'
import Typography from '@mui/material/Typography'
import type { ReactNode } from 'react'

export interface EmptyStateProps {
  /** What is missing, in one sentence: "No transfers yet." */
  text: string
  /** A second, quieter line: what would fill it, or what to try. */
  hint?: ReactNode
  /** One way forward, when there is one ("Make a transfer"). */
  action?: ReactNode
}

// The one way a page says "nothing here" (task 7B.3): a light dashed box with an icon, the
// sentence, and maybe a hint and an action. The same on every page, so an empty list never
// looks like a page that failed to load. role="status": a quiet note for screen readers.
export function EmptyState({ text, hint, action }: EmptyStateProps) {
  return (
    <Box
      role="status"
      className="EmptyState-root"
      sx={{
        border: 1,
        borderStyle: 'dashed',
        borderColor: 'divider',
        borderRadius: 1,
        bgcolor: 'background.paper',
        px: 3,
        py: 4,
        textAlign: 'center',
        maxWidth: 720,
      }}
    >
      <InboxOutlined sx={{ fontSize: 40, color: 'text.disabled' }} aria-hidden />
      <Typography sx={{ mt: 1 }}>{text}</Typography>
      {hint && (
        <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
          {hint}
        </Typography>
      )}
      {action && <Box sx={{ mt: 2 }}>{action}</Box>}
    </Box>
  )
}
