import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import FormControl from '@mui/material/FormControl'
import FormControlLabel from '@mui/material/FormControlLabel'
import FormLabel from '@mui/material/FormLabel'
import InputLabel from '@mui/material/InputLabel'
import Link from '@mui/material/Link'
import MenuItem from '@mui/material/MenuItem'
import Pagination from '@mui/material/Pagination'
import Paper from '@mui/material/Paper'
import Radio from '@mui/material/Radio'
import RadioGroup from '@mui/material/RadioGroup'
import Select from '@mui/material/Select'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useEffect, useState } from 'react'
import { Controller, useForm } from 'react-hook-form'
import { Link as RouterLink, useSearchParams } from 'react-router'
import { reportError } from '../api/reportError'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import type { User } from '../features/auth/authSlice'
import {
  useCreateStaffMutation,
  useSearchUsersQuery,
  useSetUserLockedMutation,
  type CreatedStaff,
  type NewStaff,
  type UserSearchResult,
  type UserStatus,
} from '../features/users/usersApi'
import { formatDate } from '../format/format'
import { SearchForm } from './CustomersPage'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

export const USERS_PAGE_SIZE = 20

const ROLE_TEXT: Record<User['role'], string> = { CUSTOMER: 'Customer', EMPLOYEE: 'Employee', ADMIN: 'Admin' }
const STATUS_TEXT: Record<UserStatus, string> = { ACTIVE: 'Active', LOCKED: 'Locked', DISABLED: 'Disabled' }
const ROLES = Object.keys(ROLE_TEXT) as User['role'][]
const STATUSES = Object.keys(STATUS_TEXT) as UserStatus[]

// /back-office/users (task 7.28), ADMIN only: everyone who can log in (customers and staff),
// to lock or unlock them and to create staff. The text, role, status and page are in the
// address, like the customer search. Customers link to their page (KYC, accounts); staff have
// no page of their own yet.
export function UsersPage() {
  const [params, setParams] = useSearchParams()
  const q = params.get('q') ?? ''
  const role = ROLES.find((r) => r === params.get('role'))
  const status = STATUSES.find((s) => s === params.get('status'))
  const page = Math.max(1, Math.floor(Number(params.get('page'))) || 1)
  const { data, isFetching, isError } = useSearchUsersQuery({
    query: q || undefined,
    role,
    status,
    sortBy: 'createdAt',
    direction: 'DESC',
    page: page - 1,
    size: USERS_PAGE_SIZE,
  })
  const [creating, setCreating] = useState(false)
  const [locking, setLocking] = useState<UserSearchResult | null>(null)

  const lastPage = data?.totalPages ?? 0
  useEffect(() => {
    if (lastPage > 0 && page > lastPage) {
      setParams((p) => (lastPage === 1 ? p.delete('page') : p.set('page', String(lastPage)), p), { replace: true })
    }
  }, [lastPage, page, setParams])

  // A new filter starts again at page 1.
  function setFilter(name: 'q' | 'role' | 'status', value: string) {
    setParams((p) => {
      if (value) p.set(name, value)
      else p.delete(name)
      p.delete('page')
      return p
    })
  }

  return (
    <>
      <PageHeader
        title="Users and staff"
        help="Everyone who can log in. Lock an account to sign its user out everywhere."
        action={
          <Button variant="contained" onClick={() => setCreating(true)}>
            New staff member
          </Button>
        }
      />
      <SearchForm key={q} initial={q} who="user" onSearch={(text) => setFilter('q', text)} />
      <Stack direction="row" spacing={2} sx={{ mb: 2 }}>
        <FilterSelect label="Role" value={role ?? ''} options={ROLES.map((r) => [r, ROLE_TEXT[r]])} onChange={(v) => setFilter('role', v)} />
        <FilterSelect label="Status" value={status ?? ''} options={STATUSES.map((s) => [s, STATUS_TEXT[s]])} onChange={(v) => setFilter('status', v)} />
      </Stack>

      {isError && (
        <Alert severity="info" role="status">
          The search could not be done.
        </Alert>
      )}
      {!data && isFetching && <LoadingState label="Searching" />}
      {data && data.totalElements === 0 && <EmptyState text="No user matches these filters." />}
      {data && data.totalElements > 0 && (
        <>
          <Typography sx={{ mb: 1 }} role="status">
            {data.totalElements === 1 ? '1 user' : `${data.totalElements} users`}
          </Typography>
          <TableContainer component={Paper} variant="outlined" sx={{ opacity: isFetching ? 0.6 : 1 }}>
            <Table size="small" aria-label="Users">
              <TableHead>
                <TableRow>
                  <TableCell>Name</TableCell>
                  <TableCell>Email</TableCell>
                  <TableCell>Role</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell>Joined</TableCell>
                  <TableCell align="right">Access</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.content.map((user) => (
                  <UserRow key={user.id} user={user} onLock={() => setLocking(user)} />
                ))}
              </TableBody>
            </Table>
          </TableContainer>
          {data.totalPages > 1 && (
            <Pagination
              sx={{ mt: 2 }}
              count={data.totalPages}
              page={Math.min(page, data.totalPages)}
              onChange={(_, p) => setParams((x) => (p === 1 ? x.delete('page') : x.set('page', String(p)), x))}
              aria-label="Result pages"
            />
          )}
        </>
      )}
      {creating && <CreateStaffDialog onClose={() => setCreating(false)} />}
      {locking && <LockDialog user={locking} onClose={() => setLocking(null)} />}
    </>
  )
}

function FilterSelect({ label, value, options, onChange }: { label: string; value: string; options: [string, string][]; onChange: (value: string) => void }) {
  const id = `filter-${label.toLowerCase()}`
  return (
    <FormControl size="small" sx={{ minWidth: 160 }}>
      <InputLabel id={id}>{label}</InputLabel>
      <Select labelId={id} label={label} value={value} onChange={(e) => onChange(e.target.value)}>
        <MenuItem value="">All</MenuItem>
        {options.map(([v, text]) => (
          <MenuItem key={v} value={v}>
            {text}
          </MenuItem>
        ))}
      </Select>
    </FormControl>
  )
}

function UserRow({ user, onLock }: { user: UserSearchResult; onLock: () => void }) {
  const dispatch = useAppDispatch()
  const me = useAppSelector((state) => state.auth.user?.id)
  const [setLocked, { isLoading }] = useSetUserLockedMutation()
  const name = `${user.firstName} ${user.lastName}`

  // Unlocking gives nothing away (the user still needs their password): no confirmation.
  async function unlock() {
    try {
      await setLocked({ id: user.id, locked: false }).unwrap()
      dispatch(showSnackbar({ message: `${name} can log in again.`, severity: 'success' }))
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <TableRow>
      <TableCell>
        {user.role === 'CUSTOMER' ? (
          <Link component={RouterLink} to={`/back-office/customers/${user.id}`}>
            {name}
          </Link>
        ) : (
          name
        )}
        {user.id === me && <Chip label="You" size="small" variant="outlined" sx={{ ml: 1 }} />}
      </TableCell>
      <TableCell sx={{ wordBreak: 'break-all' }}>{user.email}</TableCell>
      <TableCell>{ROLE_TEXT[user.role]}</TableCell>
      <TableCell>
        <Chip label={STATUS_TEXT[user.status]} size="small" color={user.status === 'ACTIVE' ? 'success' : 'warning'} variant="outlined" />
      </TableCell>
      <TableCell sx={{ whiteSpace: 'nowrap' }}>{formatDate(user.createdAt)}</TableCell>
      <TableCell align="right">
        {/* Never on yourself (the API refuses: an admin could lock the last admin out). */}
        {user.id !== me && user.status === 'ACTIVE' && (
          <Button size="small" color="warning" onClick={onLock} aria-label={`Lock ${name}`}>
            Lock
          </Button>
        )}
        {user.id !== me && user.status === 'LOCKED' && (
          <Button size="small" onClick={unlock} disabled={isLoading} aria-label={`Unlock ${name}`}>
            Unlock
          </Button>
        )}
      </TableCell>
    </TableRow>
  )
}

function LockDialog({ user, onClose }: { user: UserSearchResult; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [setLocked, { isLoading }] = useSetUserLockedMutation()
  const name = `${user.firstName} ${user.lastName}`

  async function onConfirm() {
    try {
      await setLocked({ id: user.id, locked: true }).unwrap()
      dispatch(showSnackbar({ message: `${name} is locked.`, severity: 'success' }))
      onClose()
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Dialog open onClose={isLoading ? undefined : onClose} aria-labelledby="lock-title" fullWidth maxWidth="xs">
      <DialogTitle id="lock-title">Lock {name}?</DialogTitle>
      <DialogContent>
        <Typography gutterBottom>They can’t log in until an admin unlocks them.</Typography>
        <Typography color="text.secondary">
          They are signed out everywhere: a page already open keeps working for at most 10 minutes. Their accounts and money don’t change.
        </Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={isLoading}>
          Cancel
        </Button>
        <Button variant="contained" color="warning" onClick={onConfirm} disabled={isLoading}>
          Lock
        </Button>
      </DialogActions>
    </Dialog>
  )
}

/** The server's limits (CreateStaffRequest). */
const NAME_MIN = 2
const NAME_MAX = 50
const EMAIL_MAX = 150

// Two steps in one dialog: the form, then the temporary password. The password is in the
// server's answer only (the database keeps its hash), so this is the one time anybody sees it.
// It lives in this dialog's state and is gone when the dialog closes; it is never cached by
// RTK Query (a mutation's result is dropped with the component) and never logged.
function CreateStaffDialog({ onClose }: { onClose: () => void }) {
  const [created, setCreated] = useState<CreatedStaff | null>(null)
  return created ? <TemporaryPassword created={created} onClose={onClose} /> : <StaffForm onCreated={setCreated} onClose={onClose} />
}

function StaffForm({ onCreated, onClose }: { onCreated: (created: CreatedStaff) => void; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [createStaff, { isLoading }] = useCreateStaffMutation()
  const { register, control, handleSubmit, setError, formState } = useForm<NewStaff>({
    defaultValues: { firstName: '', lastName: '', email: '', role: 'EMPLOYEE', language: 'FR' },
  })
  const { errors } = formState
  const name = { required: 'Required.', minLength: { value: NAME_MIN, message: `At least ${NAME_MIN} characters.` }, maxLength: { value: NAME_MAX, message: `At most ${NAME_MAX} characters.` } }

  const onSubmit = handleSubmit(async (values) => {
    try {
      const created = await createStaff({ ...values, email: values.email.trim(), firstName: values.firstName.trim(), lastName: values.lastName.trim() }).unwrap()
      onCreated(created)
    } catch (thrown) {
      // 409 on "email": already registered. It shows under the email box.
      reportError(dispatch, thrown, { setError, fields: ['email', 'firstName', 'lastName', 'role'] })
    }
  })

  return (
    <Dialog open onClose={isLoading ? undefined : onClose} aria-labelledby="staff-title" fullWidth maxWidth="sm">
      <DialogTitle id="staff-title">New staff member</DialogTitle>
      <Box component="form" onSubmit={onSubmit} noValidate aria-label="New staff member">
        <DialogContent sx={{ pt: 0 }}>
          <Typography color="text.secondary" sx={{ mb: 2 }}>
            The bank makes a temporary password. You see it once, on the next screen; they must change it at their first login.
          </Typography>
          <Stack spacing={2}>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField label="First name" {...register('firstName', name)} error={!!errors.firstName} helperText={errors.firstName?.message} fullWidth autoFocus />
              <TextField label="Last name" {...register('lastName', name)} error={!!errors.lastName} helperText={errors.lastName?.message} fullWidth />
            </Stack>
            <TextField
              label="Work email"
              type="email"
              {...register('email', {
                required: 'Required.',
                maxLength: { value: EMAIL_MAX, message: `At most ${EMAIL_MAX} characters.` },
                pattern: { value: /^[^\s@]+@[^\s@]+\.[^\s@]+$/, message: 'Not an email address.' },
              })}
              error={!!errors.email}
              helperText={errors.email?.message}
            />
            <Controller
              name="role"
              control={control}
              render={({ field }) => (
                <FormControl>
                  <FormLabel id="staff-role">Role</FormLabel>
                  <RadioGroup row aria-labelledby="staff-role" {...field}>
                    <FormControlLabel value="EMPLOYEE" control={<Radio />} label="Employee" />
                    <FormControlLabel value="ADMIN" control={<Radio />} label="Admin" />
                  </RadioGroup>
                </FormControl>
              )}
            />
            <Controller
              name="language"
              control={control}
              render={({ field }) => (
                <FormControl>
                  <FormLabel id="staff-language">Language of their emails</FormLabel>
                  <RadioGroup row aria-labelledby="staff-language" {...field}>
                    <FormControlLabel value="FR" control={<Radio />} label="French" />
                    <FormControlLabel value="EN" control={<Radio />} label="English" />
                  </RadioGroup>
                </FormControl>
              )}
            />
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={isLoading}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={isLoading}>
            {isLoading ? 'Creating…' : 'Create'}
          </Button>
        </DialogActions>
      </Box>
    </Dialog>
  )
}

function TemporaryPassword({ created, onClose }: { created: CreatedStaff; onClose: () => void }) {
  const [copied, setCopied] = useState(false)
  const { user, temporaryPassword } = created

  async function copy() {
    try {
      await navigator.clipboard.writeText(temporaryPassword)
      setCopied(true)
    } catch {
      setCopied(false) // no clipboard (an old browser, or not allowed): it can still be read.
    }
  }

  // No closing by a click outside or Escape: only the button, so the password is not lost
  // by accident before it was noted.
  return (
    <Dialog open aria-labelledby="password-title" fullWidth maxWidth="sm">
      <DialogTitle id="password-title">
        {user.firstName} {user.lastName} is created
      </DialogTitle>
      <DialogContent>
        <Typography gutterBottom>
          {ROLE_TEXT[user.role]} · {user.email}
        </Typography>
        <Alert severity="warning" sx={{ my: 2 }}>
          This temporary password is shown only now. Give it to them in person, not by email. They must change it at their first login.
        </Alert>
        <Stack direction="row" spacing={1} sx={{ alignItems: 'center' }}>
          <Box
            component="output"
            aria-label="Temporary password"
            sx={{ fontFamily: 'monospace', fontSize: '1.25rem', letterSpacing: 1, p: 1, border: 1, borderColor: 'divider', borderRadius: 1, userSelect: 'all' }}
          >
            {temporaryPassword}
          </Box>
          <Button onClick={copy}>{copied ? 'Copied' : 'Copy'}</Button>
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button variant="contained" onClick={onClose}>
          I have noted it
        </Button>
      </DialogActions>
    </Dialog>
  )
}
