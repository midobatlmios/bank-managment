import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Skeleton from '@mui/material/Skeleton'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { useId, type ReactNode } from 'react'

export interface ChartCardProps {
  title: string
  /** The answer hasn't come yet. */
  loading: boolean
  /** The call failed. */
  error: boolean
  /** The answer came, but there is nothing to draw. */
  empty: boolean
  emptyText?: string
  errorText?: string
  /**
   * The same facts as the chart, in words (DESIGN §15 "Second round"): a screen reader can't
   * read a drawing, and the exact amounts (strings from the API) are shown here, not rounded.
   */
  summary: ReactNode
  /** The height the chart will take, so the card doesn't jump when the data arrives. */
  height?: number
  /** The chart itself: only rendered once there is data. */
  children: ReactNode
  /**
   * Inside another card (an account card, task 7B.8): no border of its own, a smaller title, and
   * the summary always under the chart, since a half-width card has no room beside it.
   */
  plain?: boolean
  /** The summary under the chart on a wide screen too: for cards that share a row. */
  stacked?: boolean
  /** A control that changes what the chart shows (which account), beside the title. */
  action?: ReactNode
}

// The frame every chart sits in (task 7B.1). Each chart has four states, and they always
// look the same: a grey shape while loading, a short sentence when empty or failed, and the
// chart with its text summary beside it (under it on a phone).
// The card is a labelled region, so a screen reader (and a test) can find it by its title.
export function ChartCard({
  title,
  loading,
  error,
  empty,
  emptyText = 'Nothing to show yet.',
  errorText = 'This chart could not be loaded. Try again later.',
  summary,
  height = 240,
  children,
  plain = false,
  stacked = false,
  action,
}: ChartCardProps) {
  const titleId = useId()

  const under = plain || stacked
  let body: ReactNode
  if (loading) {
    // A skeleton the size of the chart: the page keeps its shape while it loads.
    body = <Skeleton variant="rounded" height={height} role="progressbar" aria-label={`Loading ${title}`} />
  } else if (error) {
    body = <Message height={height} text={errorText} color="error" />
  } else if (empty) {
    body = <Message height={height} text={emptyText} color="text.secondary" />
  } else {
    body = (
      <Stack direction={under ? 'column' : { xs: 'column', md: 'row' }} spacing={plain ? 0.5 : 2} sx={{ alignItems: under ? undefined : { md: 'center' } }}>
        <Box sx={{ flex: under ? undefined : 1, minWidth: 0, height }}>{children}</Box>
        <Box sx={{ width: under ? undefined : { md: 220 }, flexShrink: 0 }}>
          <Typography variant="body2" component="div" color="text.secondary">
            {summary}
          </Typography>
        </Box>
      </Stack>
    )
  }

  if (plain) {
    return (
      <Box component="section" aria-labelledby={titleId} aria-busy={loading}>
        <Typography id={titleId} variant="subtitle2" component="h3" color="text.secondary">
          {title}
        </Typography>
        {body}
      </Box>
    )
  }

  return (
    <Card component="section" variant="outlined" aria-labelledby={titleId} aria-busy={loading}>
      <CardContent>
        <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} sx={{ alignItems: { sm: 'center' }, justifyContent: 'space-between', mb: 1 }}>
          <Typography id={titleId} variant="h6" component="h2">
            {title}
          </Typography>
          {action}
        </Stack>
        {body}
      </CardContent>
    </Card>
  )
}

function Message({ text, height, color }: { text: string; height: number; color: string }) {
  return (
    <Box sx={{ height, display: 'flex', alignItems: 'center', justifyContent: 'center', textAlign: 'center' }}>
      <Typography color={color}>{text}</Typography>
    </Box>
  )
}
