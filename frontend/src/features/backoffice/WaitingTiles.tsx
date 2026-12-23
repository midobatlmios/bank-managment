import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Chip from '@mui/material/Chip'
import Link from '@mui/material/Link'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { useId, type ComponentType, type ReactNode } from 'react'
import { Link as RouterLink } from 'react-router'
import { useAppSelector } from '../../app/hooks'
import { formatCount } from '../../format/format'
import { menuFor } from '../../menu'
import { LoadingState } from '../../ui/LoadingState'
import { SEVERITIES, SEVERITY_COLORS, severityWord } from '../fraud/alertText'
import { tilesFresh, useCountHeldTransfersQuery, useCountKycWaitingQuery, useCountOpenAlertsQuery, useGetApprovalRequestersQuery } from './waitingApi'

// Counted when the page opens, then every 30 s while it stays open (DESIGN §15 "Second round").

// The tile of each page that has something waiting, by the page's address in menu.tsx.
const TILES: Record<string, ComponentType<{ to: string }>> = {
  '/back-office/kyc': KycTile,
  '/back-office/approvals': ApprovalsTile,
  '/back-office/held-transfers': HeldTransfersTile,
  '/back-office/alerts': AlertsTile,
}

// Task 7B.10: what waits for this person. The tiles come from the menu's own entries for the
// role, so a tile never leads to a page its reader may not open.
export function WaitingTiles() {
  const role = useAppSelector((state) => state.auth.user?.role)
  const items = menuFor(role).flatMap((section) => section.items).filter((item) => item.path in TILES)

  return (
    <Box
      component="section"
      aria-label="Waiting for you"
      sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(4, 1fr)' } }}
    >
      {items.map((item) => {
        const Tile = TILES[item.path]
        return <Tile key={item.path} to={item.path} />
      })}
    </Box>
  )
}

function KycTile({ to }: { to: string }) {
  const { data, isError } = useCountKycWaitingQuery(undefined, tilesFresh)
  return <CountTile to={to} title="KYC to review" count={data} failed={isError} />
}

function ApprovalsTile({ to }: { to: string }) {
  const me = useAppSelector((state) => state.auth.user?.id)
  const { data, isError } = useGetApprovalRequestersQuery(undefined, tilesFresh)
  const own = data?.filter((id) => id === me).length ?? 0
  return (
    <CountTile to={to} title="Cash approvals" count={data && data.length - own} failed={isError}>
      {/* Four eyes: the server refuses a decision on one's own request, so it isn't "waiting for you". */}
      {own > 0 && `Plus ${own} you asked for: a colleague decides.`}
    </CountTile>
  )
}

function HeldTransfersTile({ to }: { to: string }) {
  const { data, isError } = useCountHeldTransfersQuery(undefined, tilesFresh)
  return <CountTile to={to} title="Held transfers" count={data} failed={isError} />
}

function AlertsTile({ to }: { to: string }) {
  const { data, isError } = useCountOpenAlertsQuery(undefined, tilesFresh)
  const total = data && SEVERITIES.reduce((sum, s) => sum + data[s], 0)
  return (
    <CountTile to={`${to}?status=OPEN`} title="Open fraud alerts" count={total} failed={isError}>
      {data && total! > 0 && (
        <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 0.5 }}>
          {/* Worst first. Each opens the list with this severity already chosen. */}
          {SEVERITIES.filter((s) => data[s] > 0)
            .reverse()
            .map((s) => (
              <Chip
                key={s}
                component={RouterLink}
                to={`${to}?status=OPEN&severity=${s}`}
                clickable
                size="small"
                color={SEVERITY_COLORS[s]}
                label={`${severityWord(s)} ${formatCount(data[s])}`}
              />
            ))}
        </Stack>
      )}
    </CountTile>
  )
}

interface CountTileProps {
  to: string
  title: string
  count: number | undefined
  /** The last try failed. An older number is not shown then: it would look current. */
  failed: boolean
  children?: ReactNode
}

function CountTile({ to, title, count, failed, children }: CountTileProps) {
  const titleId = useId()
  return (
    <Card component="article" variant="outlined" aria-labelledby={titleId}>
      <CardContent sx={{ '&:last-child': { pb: 2 } }}>
        <Link id={titleId} component={RouterLink} to={to}>
          {title}
        </Link>
        {failed ? (
          <Typography variant="body2" color="error" sx={{ mt: 1 }}>
            Could not be counted. Trying again every 30 seconds.
          </Typography>
        ) : (
          <>
            <Typography component="p" sx={{ fontSize: '2rem', fontWeight: 600, lineHeight: 1.3 }}>
              {count === undefined ? <LoadingState inline label={`Counting: ${title}`} /> : formatCount(count)}
            </Typography>
            <Typography component="div" variant="body2" color="text.secondary">
              {children}
            </Typography>
          </>
        )}
      </CardContent>
    </Card>
  )
}
