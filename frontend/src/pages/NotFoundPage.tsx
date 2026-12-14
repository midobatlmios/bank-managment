import Button from '@mui/material/Button'
import { Link } from 'react-router'
import { PageHeader } from '../ui/PageHeader'

export function NotFoundPage() {
  return (
    <>
      <PageHeader title="Page not found" help="This address does not exist in the bank." />
      <Button component={Link} to="/" variant="contained">
        Back to the start
      </Button>
    </>
  )
}
