import Button from '@mui/material/Button'
import TextField from '@mui/material/TextField'
import { ThemeProvider } from '@mui/material/styles'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { useForm } from 'react-hook-form'
import { Provider } from 'react-redux'
import { describe, expect, it } from 'vitest'
import { useAppDispatch } from '../app/hooks'
import { makeStore } from '../app/store'
import { GlobalSnackbar } from '../shell/GlobalSnackbar'
import { server } from '../test/server'
import { theme } from '../theme'
import { baseApi } from './baseApi'
import { reportError } from './reportError'

// A form made only for these tests: the real forms come with later tasks (login in 7.6),
// but the path is the same: send, fail, then fields or snackbar.
const testApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    sendTestForm: build.mutation<void, { email: string; amount: string }>({
      query: (body) => ({ url: '/api/test-form', method: 'POST', body }),
    }),
  }),
})

function TestForm() {
  const dispatch = useAppDispatch()
  const [send] = testApi.useSendTestFormMutation()
  const { register, handleSubmit, setError, formState } = useForm({ defaultValues: { email: 'a@b.c', amount: '5' } })

  const onSubmit = handleSubmit(async (values) => {
    try {
      await send(values).unwrap() // unwrap: a failed call throws, so we land in catch
    } catch (thrown) {
      reportError(dispatch, thrown, { setError, fields: ['email', 'amount'] })
    }
  })

  return (
    <form onSubmit={onSubmit}>
      <TextField label="Email" {...register('email')} error={!!formState.errors.email} helperText={formState.errors.email?.message} />
      <TextField label="Amount" {...register('amount')} error={!!formState.errors.amount} helperText={formState.errors.amount?.message} />
      <Button type="submit">Send</Button>
    </form>
  )
}

function renderForm() {
  render(
    <Provider store={makeStore()}>
      <ThemeProvider theme={theme}>
        <TestForm />
        <GlobalSnackbar />
      </ThemeProvider>
    </Provider>,
  )
}

// The server's answer for this test, in the §12 error body.
function answer(status: number, code: string, message: string, errors: { field: string; message: string }[] = []) {
  server.use(
    http.post('/api/test-form', () =>
      HttpResponse.json({ code, message, timestamp: '2026-12-12T10:00:00Z', path: '/api/test-form', correlationId: 'corr-1', errors }, { status }),
    ),
  )
}

const send = () => userEvent.click(screen.getByRole('button', { name: 'Send' }))

describe('error handling', () => {
  it('400 with field errors: each message shows under its field', async () => {
    answer(400, 'VALIDATION_FAILED', 'Validation failed', [
      { field: 'amount', message: 'must be greater than 0' },
      { field: 'email', message: 'must be a well-formed email address' },
    ])
    renderForm()

    await send()

    expect(await screen.findByText('must be greater than 0')).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: 'Amount' })).toHaveAccessibleDescription('must be greater than 0')
    expect(screen.getByRole('textbox', { name: 'Amount' })).toHaveAttribute('aria-invalid', 'true')
    expect(screen.getByRole('textbox', { name: 'Email' })).toHaveAccessibleDescription('must be a well-formed email address')
    // Everything found a field: no snackbar on top of it.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('400 for a field the form does not have: the snackbar says it', async () => {
    answer(400, 'VALIDATION_FAILED', 'Validation failed', [{ field: 'currency', message: 'must not be blank' }])
    renderForm()

    await send()

    expect(await screen.findByRole('alert')).toHaveTextContent('currency: must not be blank')
  })

  it('409: the server message shows in the snackbar', async () => {
    answer(409, 'IDEMPOTENCY_KEY_REUSED', 'This key was already used for another request')
    renderForm()

    await send()

    expect(await screen.findByRole('alert')).toHaveTextContent('This key was already used for another request')
    expect(screen.getByRole('textbox', { name: 'Amount' })).not.toHaveAttribute('aria-invalid', 'true')
  })

  it('503: one central message, even though the screen also reports the error', async () => {
    answer(503, 'SERVICE_UNAVAILABLE', 'Service unavailable')
    renderForm()

    await send()

    // The middleware's words, not the server's "Service unavailable": if the screen had
    // reported it too, its message would have replaced this one (one snackbar at a time).
    const alerts = await screen.findAllByRole('alert')
    expect(alerts).toHaveLength(1)
    expect(alerts[0]).toHaveTextContent('The bank is not available right now. Please try again in a moment.')
    expect(alerts[0]).not.toHaveTextContent('Service unavailable')
  })

  it.each([
    [403, 'FORBIDDEN', 'You are not allowed to do this.'],
    [404, 'NOT_FOUND', 'This was not found.'],
    [500, 'INTERNAL_ERROR', 'Something went wrong on our side. Reference: corr-1'],
  ])('%i: the central message', async (status, code, text) => {
    answer(status, code, 'from the server')
    renderForm()

    await send()

    expect(await screen.findByRole('alert')).toHaveTextContent(text)
  })

  it('no answer at all: tells the user the bank cannot be reached', async () => {
    server.use(http.post('/api/test-form', () => HttpResponse.error()))
    renderForm()

    await send()

    expect(await screen.findByRole('alert')).toHaveTextContent('Cannot reach the bank')
  })

  it('the snackbar can be closed', async () => {
    answer(409, 'CONFLICT', 'Conflict')
    renderForm()
    await send()
    await screen.findByRole('alert')

    await userEvent.click(screen.getByRole('button', { name: 'Close' }))

    await expect.poll(() => screen.queryByRole('alert')).toBeNull()
  })
})
