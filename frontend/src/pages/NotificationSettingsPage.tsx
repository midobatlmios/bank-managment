import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Checkbox from '@mui/material/Checkbox'
import CircularProgress from '@mui/material/CircularProgress'
import Link from '@mui/material/Link'
import Paper from '@mui/material/Paper'
import Stack from '@mui/material/Stack'
import Table from '@mui/material/Table'
import TableBody from '@mui/material/TableBody'
import TableCell from '@mui/material/TableCell'
import TableContainer from '@mui/material/TableContainer'
import TableHead from '@mui/material/TableHead'
import TableRow from '@mui/material/TableRow'
import Typography from '@mui/material/Typography'
import { useState, type FormEvent } from 'react'
import { Link as RouterLink } from 'react-router'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { TYPE_LABELS, useGetPreferencesQuery, useUpdatePreferencesMutation, type Preference } from '../features/notifications/notificationsApi'

// Which notifications arrive in the app and by email, per type (§10). Changes apply to new
// notifications only: the server decides when each event arrives.
export function NotificationSettingsPage() {
  const { data, isLoading, isError } = useGetPreferencesQuery()
  // Kept here: the form starts afresh after a save (key below), which would forget it.
  const [justSaved, setJustSaved] = useState(false)
  return (
    <>
      <Link component={RouterLink} to="/notifications" variant="body2">
        ← Notifications
      </Link>
      <Typography variant="h1" sx={{ mt: 1 }} gutterBottom>
        Notification settings
      </Typography>
      <Typography color="text.secondary" sx={{ mb: 2, maxWidth: 640 }}>
        Choose how each kind of message reaches you. Changes apply to new messages.
      </Typography>
      {isLoading && <CircularProgress aria-label="Loading your settings" />}
      {isError && !data && (
        <Alert severity="info" role="status">
          Your settings could not be loaded.
        </Alert>
      )}
      {/* key: after a save the server's list replaces the draft. */}
      {data && <SettingsForm key={JSON.stringify(data.preferences)} saved={data.preferences} justSaved={justSaved} onSaved={setJustSaved} />}
    </>
  )
}

function SettingsForm({ saved, justSaved, onSaved }: { saved: Preference[]; justSaved: boolean; onSaved: (saved: boolean) => void }) {
  const dispatch = useAppDispatch()
  const [draft, setDraft] = useState(saved)
  const [updatePreferences, { isLoading }] = useUpdatePreferencesMutation()

  // Only the types that changed are sent: the PUT changes only the types it lists.
  const changed = draft.filter((d) => {
    const before = saved.find((s) => s.type === d.type)
    return before && (before.inApp !== d.inApp || before.email !== d.email)
  })

  function set(type: string, channel: 'inApp' | 'email', on: boolean) {
    onSaved(false)
    setDraft((rows) => rows.map((r) => (r.type === type ? { ...r, [channel]: on } : r)))
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault()
    try {
      await updatePreferences(changed.map(({ type, inApp, email }) => ({ type, inApp, email }))).unwrap()
      onSaved(true)
    } catch (thrown) {
      reportError(dispatch, thrown) // e.g. 400 naming a security type with both channels off
    }
  }

  return (
    <form aria-label="Notification settings" onSubmit={onSubmit}>
      <TableContainer component={Paper} variant="outlined" sx={{ maxWidth: 640 }}>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>Message</TableCell>
              <TableCell align="center">In the app</TableCell>
              <TableCell align="center">By email</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {draft.map((p) => {
              const label = TYPE_LABELS[p.type] ?? p.type
              // A security message must keep one way to reach you: the last one on can't be unticked.
              const lastOn = p.security && p.inApp !== p.email
              return (
                <TableRow key={p.type}>
                  <TableCell>
                    {label}
                    {p.security && (
                      <Typography variant="body2" color="text.secondary">
                        Security: at least one way stays on.
                      </Typography>
                    )}
                  </TableCell>
                  <TableCell align="center">
                    <Checkbox
                      checked={p.inApp}
                      onChange={(e) => set(p.type, 'inApp', e.target.checked)}
                      disabled={lastOn && p.inApp}
                      slotProps={{ input: { 'aria-label': `${label} in the app` } }}
                    />
                  </TableCell>
                  <TableCell align="center">
                    <Checkbox
                      checked={p.email}
                      onChange={(e) => set(p.type, 'email', e.target.checked)}
                      disabled={lastOn && p.email}
                      slotProps={{ input: { 'aria-label': `${label} by email` } }}
                    />
                  </TableCell>
                </TableRow>
              )
            })}
          </TableBody>
        </Table>
      </TableContainer>
      <Stack direction="row" spacing={2} sx={{ mt: 2, alignItems: 'center' }}>
        <Button type="submit" variant="contained" disabled={changed.length === 0 || isLoading}>
          {isLoading ? 'Saving…' : 'Save'}
        </Button>
        {justSaved && (
          <Typography role="status" color="success.main">
            Saved.
          </Typography>
        )}
      </Stack>
    </form>
  )
}
