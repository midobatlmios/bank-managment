import Button from '@mui/material/Button'
import Stack from '@mui/material/Stack'
import { Link as RouterLink } from 'react-router'
import { useAppSelector } from '../app/hooks'
import { DashboardPage } from './DashboardPage'
import { PageHeader } from '../ui/PageHeader'

// "/" is the customer's dashboard. Everyone else gets a short welcome with where to go next.
export function HomePage() {
  const { user, sessionChecked } = useAppSelector((state) => state.auth)

  if (!sessionChecked) {
    return null // a moment, until the startup refresh says who is here (7.7)
  }
  if (user?.role === 'CUSTOMER') {
    return <DashboardPage />
  }
  return (
    <>
      <PageHeader title="Welcome" help={user ? undefined : 'Log in to see your accounts, or sign up to become a customer.'} />
      {user ? (
        <Button component={RouterLink} to="/back-office" variant="contained">
          Go to the back office
        </Button>
      ) : (
        <Stack direction="row" spacing={2}>
          <Button component={RouterLink} to="/login" variant="contained">
            Log in
          </Button>
          <Button component={RouterLink} to="/signup">
            Open an account
          </Button>
        </Stack>
      )}
    </>
  )
}
