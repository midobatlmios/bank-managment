import Button from '@mui/material/Button'
import Typography from '@mui/material/Typography'
import { Link } from 'react-router'

export function NotFoundPage() {
  return (
    <>
      <Typography variant="h1" gutterBottom>
        Page not found
      </Typography>
      <Typography gutterBottom>This address does not exist in the bank.</Typography>
      <Button component={Link} to="/" variant="contained">
        Back to the start
      </Button>
    </>
  )
}
