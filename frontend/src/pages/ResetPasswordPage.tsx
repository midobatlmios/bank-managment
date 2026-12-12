import { zodResolver } from '@hookform/resolvers/zod'
import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Link from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useEffect, useState } from 'react'
import { useForm } from 'react-hook-form'
import { Link as RouterLink, useNavigate, useSearchParams } from 'react-router'
import { z } from 'zod'
import { baseApi } from '../api/baseApi'
import { toApiError } from '../api/errors'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useResetPasswordMutation } from '../features/auth/authApi'
import { loggedOut } from '../features/auth/authSlice'
import { newPasswordRule } from '../features/auth/passwordRules'

const schema = z
  .object({ newPassword: newPasswordRule, confirmPassword: z.string() })
  .refine((v) => v.confirmPassword === v.newPassword, { path: ['confirmPassword'], message: 'The two passwords are not the same.' })

type Form = z.infer<typeof schema>

// Opened from the link in the reset email: /reset-password?token=...
export function ResetPasswordPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const [searchParams] = useSearchParams()
  // Read the token once and keep it in memory (useState keeps the first value).
  const [token] = useState(() => searchParams.get('token') ?? '')
  const [linkBroken, setLinkBroken] = useState(token === '')
  const [resetPassword, { isLoading }] = useResetPasswordMutation()
  const { register, handleSubmit, setError, formState } = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: { newPassword: '', confirmPassword: '' },
  })
  const { errors } = formState

  // Then take it out of the address bar: a token left in the browser history could be found
  // and used by someone else on this computer while it is still valid.
  useEffect(() => {
    if (searchParams.has('token')) {
      navigate('/reset-password', { replace: true })
    }
  }, [searchParams, navigate])

  const onSubmit = handleSubmit(async ({ newPassword }) => {
    try {
      await resetPassword({ token, newPassword }).unwrap()
      // The server ended every session of this user, this one too if they were logged in.
      dispatch(loggedOut())
      dispatch(baseApi.util.resetApiState())
      dispatch(showSnackbar({ message: 'Your password was changed. Log in with the new one.', severity: 'success' }))
      navigate('/login', { replace: true })
    } catch (thrown) {
      const error = toApiError(thrown as Parameters<typeof toApiError>[0])
      if (error.errors.some((e) => e.field === 'token')) {
        // Unknown, expired or already used: the server gives one answer for all three.
        setLinkBroken(true)
      } else if (error.code === 'ACCOUNT_LOCKED') {
        dispatch(showSnackbar({ message: error.message, severity: 'error' }))
      } else {
        reportError(dispatch, thrown, { setError, fields: ['newPassword'] })
      }
    }
  })

  return (
    <Paper variant="outlined" sx={{ maxWidth: 460, mx: 'auto', mt: { xs: 2, md: 6 }, p: { xs: 2, sm: 4 } }}>
      <Typography variant="h1" gutterBottom>
        Choose a new password
      </Typography>
      {linkBroken ? (
        <Stack spacing={2}>
          <Alert severity="error">This link is invalid or has expired. A link works once, for 30 minutes.</Alert>
          <Button component={RouterLink} to="/forgot-password" variant="contained">
            Ask for a new link
          </Button>
        </Stack>
      ) : (
        <form onSubmit={onSubmit} noValidate aria-label="Reset password">
          <Stack spacing={2}>
            <TextField
              label="New password"
              type="password"
              autoComplete="new-password"
              autoFocus
              {...register('newPassword')}
              error={!!errors.newPassword}
              helperText={errors.newPassword?.message ?? 'At least 10 characters, with an upper-case letter, a lower-case letter and a digit.'}
            />
            <TextField
              label="Repeat the new password"
              type="password"
              autoComplete="new-password"
              {...register('confirmPassword')}
              error={!!errors.confirmPassword}
              helperText={errors.confirmPassword?.message}
            />
            <Button type="submit" variant="contained" size="large" loading={isLoading}>
              Save the new password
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
