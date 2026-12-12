import type { FieldValues, Path, UseFormSetError } from 'react-hook-form'
import type { AppDispatch } from '../app/store'
import { showSnackbar } from '../app/snackbarSlice'
import { isHandledCentrally, toApiError } from './errors'

interface FormLink<T extends FieldValues> {
  setError: UseFormSetError<T>
  /** The form's field names: a server error for another field goes to the snackbar. */
  fields: readonly Path<T>[]
}

// What a screen calls when one of its own requests fails (a mutation's .unwrap() throws):
// - errors the middleware already showed (403, 404, 5xx...) → nothing more, no double message;
// - field errors (400 VALIDATION_FAILED) → under the right fields of the form;
// - everything else (409, 422, a field the form doesn't have) → the snackbar, with the
//   server's message, which says what went wrong ("Insufficient funds").
export function reportError<T extends FieldValues>(dispatch: AppDispatch, thrown: unknown, form?: FormLink<T>) {
  const error = toApiError(thrown as Parameters<typeof toApiError>[0])
  if (isHandledCentrally(error)) {
    return
  }
  const left = []
  for (const fieldError of error.errors) {
    const field = form?.fields.find((name) => name === fieldError.field)
    if (form && field) {
      form.setError(field, { type: 'server', message: fieldError.message }, { shouldFocus: true })
    } else {
      left.push(fieldError)
    }
  }
  if (error.errors.length === 0) {
    dispatch(showSnackbar({ message: error.message, severity: 'error' }))
  } else if (left.length > 0) {
    dispatch(showSnackbar({ message: left.map((e) => `${e.field}: ${e.message}`).join('. '), severity: 'error' }))
  }
}
