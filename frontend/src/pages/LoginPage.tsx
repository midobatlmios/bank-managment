import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import MuiLink from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link, useLocation, useNavigate } from 'react-router'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useLoginMutation } from '../features/auth/authApi'
import { PageHeader } from '../ui/PageHeader'

interface LoginForm {
  email: string
  password: string
}

// Answers the login page explains itself, next to the form, instead of in the snackbar:
// they are the normal "it didn't work, here is why" of a login, not surprises.
const OWN_CODES = new Set(['INVALID_CREDENTIALS', 'ACCOUNT_LOCKED'])

export function LoginPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const location = useLocation()
  const [login, { isLoading }] = useLoginMutation()
  const [problem, setProblem] = useState<string | null>(null)
  const { register, handleSubmit, setError, formState } = useForm<LoginForm>({ defaultValues: { email: '', password: '' } })
  const { errors } = formState

  const onSubmit = handleSubmit(async (values) => {
    setProblem(null)
    try {
      const { user } = await login(values).unwrap()
      if (user.mustChangePassword) {
        // A temporary password (new staff, seeded admin): the server allows nothing else
        // until it is changed (§6.1, pwdChange claim).
        navigate('/change-password', { replace: true })
      } else {
        // Back to the page that asked for a login (task 7.8 sets "from"), or the start.
        const from = (location.state as { from?: string } | null)?.from
        navigate(from ?? '/', { replace: true })
      }
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (OWN_CODES.has(error.code)) {
        // One message for a wrong email and a wrong password: saying which one was wrong
        // would tell an attacker which emails have an account.
        setProblem(error.code === 'INVALID_CREDENTIALS' ? 'Wrong email or password.' : error.message)
      } else {
        reportError(dispatch, thrown, { setError, fields: ['email', 'password'] })
      }
    }
  })

  return (
    <Paper variant="outlined" sx={{ maxWidth: 420, mx: 'auto', mt: { xs: 2, md: 6 }, p: { xs: 2, sm: 4 } }}>
      <PageHeader title="Log in" />
      <form onSubmit={onSubmit} noValidate aria-label="Log in">
        <Stack spacing={2}>
          {problem && <Alert severity="error">{problem}</Alert>}
          <TextField
            label="Email"
            type="email"
            autoComplete="username"
            autoFocus
            {...register('email', { required: 'Enter your email.', maxLength: { value: 150, message: 'At most 150 characters.' } })}
            error={!!errors.email}
            helperText={errors.email?.message}
          />
          <TextField
            label="Password"
            type="password"
            autoComplete="current-password"
            {...register('password', { required: 'Enter your password.', maxLength: { value: 200, message: 'At most 200 characters.' } })}
            error={!!errors.password}
            helperText={errors.password?.message}
          />
          <Button type="submit" variant="contained" size="large" loading={isLoading}>
            Log in
          </Button>
          <MuiLink component={Link} to="/forgot-password" variant="body2">
            Forgot your password?
          </MuiLink>
          <Typography variant="body2">
            New to the bank?{' '}
            <MuiLink component={Link} to="/signup">
              Open an account
            </MuiLink>
          </Typography>
        </Stack>
      </form>
    </Paper>
  )
}
