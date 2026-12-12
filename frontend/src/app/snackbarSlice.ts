import { createSlice, type PayloadAction } from '@reduxjs/toolkit'

export type SnackbarSeverity = 'error' | 'warning' | 'info' | 'success'

interface SnackbarState {
  message: string | null
  severity: SnackbarSeverity
  /** Grows with every message, so the same text twice still shows again. */
  key: number
}

const initialState: SnackbarState = { message: null, severity: 'info', key: 0 }

// The short message at the bottom of the screen. It lives in Redux so that any code can show
// one, even code that is not a component (the error middleware). One at a time: a new
// message replaces the old one.
export const snackbarSlice = createSlice({
  name: 'snackbar',
  initialState,
  reducers: {
    showSnackbar(state, action: PayloadAction<{ message: string; severity?: SnackbarSeverity }>) {
      state.message = action.payload.message
      state.severity = action.payload.severity ?? 'info'
      state.key += 1
    },
    hideSnackbar(state) {
      state.message = null
    },
  },
})

export const { showSnackbar, hideSnackbar } = snackbarSlice.actions
