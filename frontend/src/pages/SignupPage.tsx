import { zodResolver } from '@hookform/resolvers/zod'
import Button from '@mui/material/Button'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import TextField, { type TextFieldProps } from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { Controller, useForm } from 'react-hook-form'
import { Link as RouterLink, useNavigate } from 'react-router'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { useSignupMutation } from '../features/auth/authApi'
import { signupSchema, signupServerFields, type SignupForm } from '../features/auth/signupSchema'
import { bankToday } from '../format/format'

export function SignupPage() {
  const dispatch = useAppDispatch()
  const navigate = useNavigate()
  const [signup, { isLoading }] = useSignupMutation()
  const { register, control, handleSubmit, setError, formState } = useForm<SignupForm>({
    resolver: zodResolver(signupSchema),
    defaultValues: { firstName: '', lastName: '', email: '', phone: '', nationalId: '', dateOfBirth: '', language: 'FR', password: '', confirmPassword: '' },
  })
  const { errors } = formState

  const onSubmit = handleSubmit(async (values) => {
    // confirmPassword stays in the browser: the server never needs it.
    const { firstName, lastName, email, phone, nationalId, dateOfBirth, language, password } = values
    try {
      await signup({ firstName, lastName, email, phone, nationalId, dateOfBirth, language, password }).unwrap()
      navigate('/kyc-pending', { replace: true })
    } catch (thrown) {
      // A rule only the server can check (an email already registered: 409 on "email") or
      // one we missed comes back naming its field, and shows under it.
      reportError(dispatch, thrown, { setError, fields: signupServerFields })
    }
  })

  // One text field, wired to the form: its error shows under it, or else the hint.
  const field = (name: keyof SignupForm, label: string, props: TextFieldProps = {}, hint?: string) => (
    <TextField label={label} {...register(name)} error={!!errors[name]} helperText={errors[name]?.message ?? hint} {...props} />
  )

  return (
    <Paper variant="outlined" sx={{ maxWidth: 560, mx: 'auto', mt: { xs: 2, md: 4 }, p: { xs: 2, sm: 4 } }}>
      <Typography variant="h1" gutterBottom>
        Open an account
      </Typography>
      <Typography color="text.secondary" gutterBottom>
        We check your identity before you can open accounts. This usually takes a working day.
      </Typography>
      <form onSubmit={onSubmit} noValidate aria-label="Sign up">
        <Stack spacing={2} sx={{ mt: 2 }}>
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            {field('firstName', 'First name', { autoComplete: 'given-name', fullWidth: true, autoFocus: true })}
            {field('lastName', 'Last name', { autoComplete: 'family-name', fullWidth: true })}
          </Stack>
          {field('email', 'Email', { type: 'email', autoComplete: 'email' })}
          {field('phone', 'Phone', { type: 'tel', autoComplete: 'tel' }, 'International format, e.g. +212612345678')}
          <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
            {field('nationalId', 'National ID', { fullWidth: true }, 'As on your ID card, e.g. AB123456')}
            {field('dateOfBirth', 'Date of birth', {
              type: 'date',
              autoComplete: 'bday',
              fullWidth: true,
              slotProps: { inputLabel: { shrink: true }, htmlInput: { max: bankToday() } },
            })}
          </Stack>
          {/* MUI's select is not a real <select>, so register() can't read it; a Controller
              passes the value between the form and the component instead. */}
          <Controller
            name="language"
            control={control}
            render={({ field: { ref, ...rest } }) => (
              <TextField select label="Language for emails" inputRef={ref} {...rest}>
                <MenuItem value="FR">Français</MenuItem>
                <MenuItem value="EN">English</MenuItem>
              </TextField>
            )}
          />
          {field('password', 'Password', { type: 'password', autoComplete: 'new-password' }, 'At least 10 characters, with an upper-case letter, a lower-case letter and a digit.')}
          {field('confirmPassword', 'Repeat the password', { type: 'password', autoComplete: 'new-password' })}
          <Button type="submit" variant="contained" size="large" loading={isLoading}>
            Sign up
          </Button>
          <Typography variant="body2">
            Already a customer?{' '}
            <Link component={RouterLink} to="/login">
              Log in
            </Link>
          </Typography>
        </Stack>
      </form>
    </Paper>
  )
}
