import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Chip, { type ChipProps } from '@mui/material/Chip'
import Typography from '@mui/material/Typography'
import { useId } from 'react'
import { LoadingState } from '../../ui/LoadingState'
import { useGetServiceHealthQuery, type Health, type ServiceName } from './healthApi'
import { tilesFresh } from './waitingApi'

// What each service does, in the admin's words. Its real name stands under it: the logs use that.
const SERVICES: { name: ServiceName; does: string }[] = [
  { name: 'api-gateway', does: 'Gateway' },
  { name: 'auth-service', does: 'Login and users' },
  { name: 'ledger-service', does: 'Accounts and transfers' },
  { name: 'fraud-service', does: 'Fraud checks' },
  { name: 'notification-service', does: 'Notifications and emails' },
]

const CHIPS: Record<Health, ChipProps> = {
  UP: { label: 'UP', color: 'success' },
  DOWN: { label: 'DOWN', color: 'error' },
  UNKNOWN: { label: 'Unknown', color: 'default' },
}

// Task 7B.15: is every part of the bank running? For an admin; asked when the page opens, then
// every 30 s like the tiles above it.
export function ServiceHealth() {
  // One question per service, not one for all five: a service that hangs (the gateway waits 10 s
  // for it) keeps only its own line waiting.
  const answers: Record<ServiceName, Health | undefined> = {
    'api-gateway': useHealth('api-gateway'),
    'auth-service': useHealth('auth-service'),
    'ledger-service': useHealth('ledger-service'),
    'fraud-service': useHealth('fraud-service'),
    'notification-service': useHealth('notification-service'),
  }

  return (
    <Card component="section" variant="outlined" aria-labelledby="services" sx={{ mt: 3 }}>
      <CardContent sx={{ '&:last-child': { pb: 2 } }}>
        <Typography id="services" variant="h6" component="h2">
          Services
        </Typography>
        {/* role="status": a screen reader says this sentence when it changes. */}
        <Typography role="status" variant="body2" color="text.secondary">
          {inOneSentence(answers)}
        </Typography>
        <Box
          component="ul"
          sx={{ listStyle: 'none', p: 0, m: 0, mt: 2, display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(5, 1fr)' } }}
        >
          {SERVICES.map(({ name, does }) => (
            <ServiceLine key={name} name={name} does={does} health={answers[name]} />
          ))}
        </Box>
      </CardContent>
    </Card>
  )
}

function useHealth(service: ServiceName) {
  return useGetServiceHealthQuery(service, tilesFresh).data
}

function inOneSentence(answers: Record<ServiceName, Health | undefined>) {
  if (answers['api-gateway'] === 'DOWN') return 'The gateway is down, so the other services cannot be checked.'
  const down = SERVICES.filter((s) => answers[s.name] === 'DOWN')
  if (down.length > 0) return `Down: ${down.map((s) => s.does).join(', ')}.`
  return SERVICES.every((s) => answers[s.name] === 'UP') ? 'All services are up.' : 'Not every service has answered yet.'
}

function ServiceLine({ name, does, health }: { name: ServiceName; does: string; health: Health | undefined }) {
  const titleId = useId()
  return (
    // Badge and name side by side; on a wide screen, five narrow columns, the badge goes on top.
    <Box
      component="li"
      aria-labelledby={titleId}
      sx={{ display: 'flex', flexDirection: { lg: 'column' }, alignItems: { xs: 'center', lg: 'flex-start' }, columnGap: 1.5, rowGap: 0.5 }}
    >
      {/* One width for every state, so the names stay in line and nothing moves when one changes. */}
      <Box sx={{ width: 76, flexShrink: 0 }}>
        {health ? <Chip size="small" {...CHIPS[health]} sx={{ width: '100%' }} /> : <LoadingState inline label={`Asking ${name}`} />}
      </Box>
      <Box sx={{ minWidth: 0 }}>
        <Typography id={titleId} variant="body2">
          {does}
        </Typography>
        <Typography variant="caption" color="text.secondary">
          {name}
        </Typography>
      </Box>
    </Box>
  )
}
