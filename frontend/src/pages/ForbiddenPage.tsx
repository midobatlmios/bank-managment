import Button from '@mui/material/Button'
import { Link } from 'react-router'
import { PageHeader } from '../ui/PageHeader'

// The 403 page: logged in, but this page is not for your role.
export function ForbiddenPage() {
  return (
    <>
      <PageHeader title="No access" help="This page is not available with your role." />
      <Button component={Link} to="/" variant="contained">
        Back to the start
      </Button>
    </>
  )
}
