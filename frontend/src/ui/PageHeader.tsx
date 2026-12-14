import Box from '@mui/material/Box'
import Link from '@mui/material/Link'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { useEffect, type ReactNode } from 'react'
import { Link as RouterLink } from 'react-router'

export interface PageHeaderProps {
  /** The page's name: the h1, and the browser tab's title. */
  title: string
  /** One short line under the title: what this page is for. */
  help?: ReactNode
  /** The page's main action (a button or two), on the right; under the title on a phone. */
  action?: ReactNode
  /** Where "back" goes, above the title: a parent page (not the browser's history). */
  back?: { to: string; label: string }
}

// The top of every page (task 7B.3): the same place for the title, the help line and the
// main action, so each page reads the same way. The route test (pages.test.tsx) checks that
// every route shows one. It also names the browser tab, so tabs and history read "Approvals · Bank".
export function PageHeader({ title, help, action, back }: PageHeaderProps) {
  useEffect(() => {
    document.title = `${title} · Bank`
  }, [title])

  return (
    <Box className="PageHeader-root" sx={{ mb: 3 }}>
      {back && (
        <Link component={RouterLink} to={back.to} variant="body2" sx={{ display: 'inline-block', mb: 1 }}>
          ← {back.label}
        </Link>
      )}
      <Stack direction={{ xs: 'column', sm: 'row' }} sx={{ justifyContent: 'space-between', alignItems: { sm: 'center' }, gap: 1.5 }}>
        <Typography variant="h1">{title}</Typography>
        {action && <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, flexShrink: 0 }}>{action}</Box>}
      </Stack>
      {help && (
        // A div, not a p: the help may hold chips or links, which can't sit inside a <p>.
        <Typography component="div" color="text.secondary" sx={{ mt: 1, maxWidth: 720 }}>
          {help}
        </Typography>
      )}
    </Box>
  )
}
