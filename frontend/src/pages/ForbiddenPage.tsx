import Button from '@mui/material/Button'
import Typography from '@mui/material/Typography'
import { Link } from 'react-router'

// The 403 page: logged in, but this page is not for your role.
export function ForbiddenPage() {
  return (
    <>
      <Typography variant="h1" gutterBottom>
        No access
      </Typography>
      <Typography gutterBottom>This page is not available with your role.</Typography>
      <Button component={Link} to="/" variant="contained">
        Back to the start
      </Button>
    </>
  )
}
