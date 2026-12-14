import { zodResolver } from '@hookform/resolvers/zod'
import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Link from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link as RouterLink } from 'react-router'
import { z } from 'zod'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useForgotPasswordMutation } from '../features/auth/authApi'
import { PageHeader } from '../ui/PageHeader'

const schema = z.object({
  email: z.string().trim().min(1, 'Enter your email.').max(150, 'At most 150 characters.').pipe(z.email('Enter a valid email.')),
})

type Form = z.infer<typeof schema>

export function ForgotPasswordPage() {
  const dispatch = useAppDispatch()
  const [forgotPassword, { isLoading }] = useForgotPasswordMutation()
  const [sentMessage, setSentMessage] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState } = useForm<Form>({ resolver: zodResolver(schema), defaultValues: { email: '' } })

  const onSubmit = handleSubmit(async (values) => {
    try {
      const { message } = await forgotPassword(values).unwrap()
      // The server's own words, the same for every email (no "this email is unknown").
      setSentMessage(message)
    } catch (thrown) {
      reportError(dispatch, thrown, { setError, fields: ['email'] })
    }
  })

  return (
    <Paper variant="outlined" sx={{ maxWidth: 420, mx: 'auto', mt: { xs: 2, md: 6 }, p: { xs: 2, sm: 4 } }}>
      <PageHeader title="Forgot your password?" />
      {sentMessage ? (
        <Stack spacing={2}>
          <Alert severity="success">{sentMessage}</Alert>
          <Typography>The link works for 30 minutes, once. Check your spam folder if nothing arrives.</Typography>
          <Link component={RouterLink} to="/login">
            Back to the login page
          </Link>
        </Stack>
      ) : (
        <form onSubmit={onSubmit} noValidate aria-label="Forgot password">
          <Stack spacing={2}>
            <Typography color="text.secondary">Enter your email and we will send you a link to choose a new password.</Typography>
            <TextField
              label="Email"
              type="email"
              autoComplete="username"
              autoFocus
              {...register('email')}
              error={!!formState.errors.email}
              helperText={formState.errors.email?.message}
            />
            <Button type="submit" variant="contained" size="large" loading={isLoading}>
              Send the link
            </Button>
            <Link component={RouterLink} to="/login" variant="body2">
              Back to the login page
            </Link>
          </Stack>
        </form>
      )}
    </Paper>
  )
}
