import { describe, expect, it } from 'vitest'
import { centralMessage, isHandledCentrally, toApiError } from './errors'

describe('toApiError', () => {
  it('reads our error body', () => {
    const error = toApiError({
      status: 400,
      data: {
        code: 'VALIDATION_FAILED',
        message: 'Validation failed',
        correlationId: 'abc',
        errors: [{ field: 'amount', message: 'must be greater than 0' }, { nonsense: true }],
      },
    })

    expect(error).toEqual({
      status: 400,
      code: 'VALIDATION_FAILED',
      message: 'Validation failed',
      correlationId: 'abc',
      // An entry without field/message is dropped, not shown as "undefined".
      errors: [{ field: 'amount', message: 'must be greater than 0' }],
    })
  })

  it('copes with an answer that is not our body', () => {
    expect(toApiError({ status: 502, data: '<html>Bad gateway</html>' })).toMatchObject({ status: 502, code: 'INTERNAL_ERROR', errors: [] })
    expect(toApiError({ status: 'PARSING_ERROR', originalStatus: 500, data: '<html>', error: 'SyntaxError' })).toMatchObject({ status: 500 })
  })

  it('turns no answer at all into a network error', () => {
    expect(toApiError({ status: 'FETCH_ERROR', error: 'TypeError: fetch failed' })).toMatchObject({ status: null, code: 'NETWORK_ERROR' })
    expect(toApiError({ status: 'TIMEOUT_ERROR', error: 'AbortError' })).toMatchObject({ status: null, code: 'NETWORK_ERROR' })
  })

  it('treats a bug in our own code as a client error', () => {
    expect(toApiError({ name: 'TypeError', message: 'x is undefined' })).toMatchObject({ status: null, code: 'CLIENT_ERROR' })
    expect(toApiError(undefined)).toMatchObject({ code: 'CLIENT_ERROR' })
  })
})

describe('which errors one place handles', () => {
  const at = (status: number | null, code = 'X') => ({ status, code, message: 'm', errors: [] })

  it.each([403, 404, 429, 500, 503])('%i: handled centrally', (status) => {
    expect(isHandledCentrally(at(status))).toBe(true)
  })

  it.each([400, 401, 409, 422])('%i: left to the screen', (status) => {
    expect(isHandledCentrally(at(status))).toBe(false)
  })

  it('403 FORBIDDEN is central, but 403 codes that say more go to the screen', () => {
    expect(isHandledCentrally(at(403, 'FORBIDDEN'))).toBe(true)
    expect(isHandledCentrally(at(403, 'ACCOUNT_LOCKED'))).toBe(false)
    expect(isHandledCentrally(at(403, 'KYC_NOT_VERIFIED'))).toBe(false)
  })

  it('no answer: handled centrally, but a bug in the page is not', () => {
    expect(isHandledCentrally(at(null, 'NETWORK_ERROR'))).toBe(true)
    expect(isHandledCentrally(at(null, 'CLIENT_ERROR'))).toBe(false)
  })

  it('a 500 shows the reference for support', () => {
    expect(centralMessage({ ...at(500), correlationId: '4f1c' })).toBe('Something went wrong on our side. Reference: 4f1c')
  })
})
