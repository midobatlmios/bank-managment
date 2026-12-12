import { zodResolver } from '@hookform/resolvers/zod'
import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useForm } from 'react-hook-form'
import { useNavigate } from 'react-router'
import { z } from 'zod'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import { useChangePasswordMutation } from '../features/auth/authApi'
import { newPasswordRule } from '../features/auth/passwordRules'

// The form's rules in one place (zod): each field's own rules, then the ones that compare
// two fields. zodResolver hands them to React Hook Form, which shows each message under its
// field.
const schema = z
  .object({
    currentPassword: z.string().min(1, 'Enter your current password.'),
    newPassword: newPasswordRule,
    confirmPassword: z.string(),
  })
  .refine((v) => v.newPassword !== v.currentPassword, { path: ['newPassword'], message: 'Choose a password different from the current one.' })
  .refine((v) => v.confirmPassword === v.newPassword, { path: ['confirmPassword'], message: 'The two new passwords are not the same.' })

type Form = z.infer<typeof schema>

export function ChangePasswordPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const mustChange = useAppSelector((state) => state.auth.user?.mustChangePassword ?? false)
  const [changePassword, { isLoading }] = useChangePasswordMutation()
  const { register, handleSubmit, setError, formState } = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: { currentPassword: '', newPassword: '', confirmPassword: '' },
  })
  const { errors } = formState

  const onSubmit = handleSubmit(async ({ currentPassword, newPassword }) => {
    try {
      await changePassword({ currentPassword, newPassword }).unwrap()
      dispatch(showSnackbar({ message: 'Your password was changed. Other devices were logged out.', severity: 'success' }))
      navigate('/', { replace: true })
    } catch (thrown) {
      // A wrong current password is a 400 on currentPassword: it shows under that field.
      reportError(dispatch, thrown, { setError, fields: ['currentPassword', 'newPassword'] })
    }
  })

  return (
    <Paper variant="outlined" sx={{ maxWidth: 460, mx: 'auto', mt: { xs: 2, md: 6 }, p: { xs: 2, sm: 4 } }}>
      <Typography variant="h1" gutterBottom>
        Change your password
      </Typography>
      {mustChange && (
        <Alert severity="info" sx={{ mb: 2 }}>
          You are using a temporary password. Choose your own before going on.
        </Alert>
      )}
      <form onSubmit={onSubmit} noValidate aria-label="Change password">
        <Stack spacing={2}>
          <TextField
            label="Current password"
            type="password"
            autoComplete="current-password"
            autoFocus
            {...register('currentPassword')}
            error={!!errors.currentPassword}
            helperText={errors.currentPassword?.message}
          />
          <TextField
            label="New password"
            type="password"
            autoComplete="new-password"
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
            Change password
          </Button>
        </Stack>
      </form>
    </Paper>
  )
}
