import { configureStore } from '@reduxjs/toolkit'
import { baseApi } from '../api/baseApi'
import { errorMiddleware } from '../api/errorMiddleware'
import { authSlice } from '../features/auth/authSlice'
import { snackbarSlice } from './snackbarSlice'

// A function, not one shared store: each test makes a fresh store, so data cached by one
// test (RTK Query keeps answers in the store) never shows up in the next one.
export function makeStore() {
  return configureStore({
    reducer: {
      [baseApi.reducerPath]: baseApi.reducer,
      [snackbarSlice.name]: snackbarSlice.reducer,
      [authSlice.name]: authSlice.reducer,
    },
    // RTK Query's middleware does the work behind the hooks: it runs the calls, keeps the
    // cache, and drops cached answers no screen uses any more. errorMiddleware shows the
    // errors that mean the same on every screen.
    middleware: (getDefault) => getDefault().concat(baseApi.middleware, errorMiddleware),
  })
}

export type AppStore = ReturnType<typeof makeStore>
export type RootState = ReturnType<AppStore['getState']>
export type AppDispatch = AppStore['dispatch']
