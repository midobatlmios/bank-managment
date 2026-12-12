import Button from '@mui/material/Button'
import Stack from '@mui/material/Stack'
import Typography from '@mui/material/Typography'
import { Link as RouterLink } from 'react-router'
import { useAppSelector } from '../app/hooks'
import { DashboardPage } from './DashboardPage'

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
      <Typography variant="h1" gutterBottom>
        Welcome
      </Typography>
      {user ? (
        <Button component={RouterLink} to={user.role === 'ADMIN' ? '/admin' : '/staff'} variant="contained">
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
