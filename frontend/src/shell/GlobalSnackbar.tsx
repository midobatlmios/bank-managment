import Alert from '@mui/material/Alert'
import Snackbar from '@mui/material/Snackbar'
import { useAppDispatch, useAppSelector } from '../app/hooks'
import { hideSnackbar } from '../app/snackbarSlice'

// Shows the message held in the snackbar slice, for 6 seconds or until closed.
export function GlobalSnackbar() {
  const { message, severity, key } = useAppSelector((state) => state.snackbar)
  const dispatch = useAppDispatch()

  return (
    <Snackbar
      key={key}
      open={message !== null}
      autoHideDuration={6000}
      onClose={(_, reason) => reason !== 'clickaway' && dispatch(hideSnackbar())}
      anchorOrigin={{ vertical: 'bottom', horizontal: 'center' }}
    >
      <Alert severity={severity} variant="filled" onClose={() => dispatch(hideSnackbar())} sx={{ width: '100%' }}>
        {message}
      </Alert>
    </Snackbar>
  )
}
