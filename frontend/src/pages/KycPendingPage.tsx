import Alert from '@mui/material/Alert'
import Paper from '@mui/material/Paper'
import Typography from '@mui/material/Typography'
import { useAppSelector } from '../app/hooks'
import { PageHeader } from '../ui/PageHeader'

// After signing up: the customer is logged in, but KYC is PENDING, so the bank refuses to
// open accounts (403 KYC_NOT_VERIFIED) until an employee checks their identity (7.22).
export function KycPendingPage() {
  const user = useAppSelector((state) => state.auth.user)

  return (
    <Paper variant="outlined" sx={{ maxWidth: 560, mx: 'auto', mt: { xs: 2, md: 6 }, p: { xs: 2, sm: 4 } }}>
      <PageHeader title={`Welcome${user ? `, ${user.firstName}` : ''}`} />
      {user?.kycStatus === 'REJECTED' ? (
        <Alert severity="error">We could not confirm your identity. Please contact the bank.</Alert>
      ) : user?.kycStatus === 'VERIFIED' ? (
        <Alert severity="success">Your identity is confirmed. You can open accounts now.</Alert>
      ) : (
        <>
          <Alert severity="info" sx={{ mb: 2 }}>
            Your identity check is pending.
          </Alert>
          <Typography gutterBottom>
            A bank employee will check your details, usually within a working day. You will get an email when it is done, and then you can
            open your first account.
          </Typography>
        </>
      )}
    </Paper>
  )
}
