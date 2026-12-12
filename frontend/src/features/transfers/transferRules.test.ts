import { describe, expect, it } from 'vitest'
import { hasValidCheckKey, normalizeAccountNumber } from './accountNumber'
import { AMOUNT_PATTERN, limitToCents, normalizeAmount, toCents } from './amount'

describe('account numbers (§8.2)', () => {
  it('accepts real numbers of the bank (seen live)', () => {
    expect(hasValidCheckKey('127001000000000000101166')).toBe(true)
    expect(hasValidCheckKey('127001000000000000080677')).toBe(true)
  })

  it('catches one wrong digit and two swapped digits', () => {
    expect(hasValidCheckKey('127001000000000000101167')).toBe(false)
    expect(hasValidCheckKey('127001000000000000101966')).toBe(false)
    expect(hasValidCheckKey('127001000000000000011166')).toBe(false)
  })

  it('needs exactly 24 digits', () => {
    expect(hasValidCheckKey('12700100000000000010116')).toBe(false)
    expect(hasValidCheckKey('12700100000000000010116a')).toBe(false)
  })

  it('takes numbers typed with spaces or dashes', () => {
    expect(normalizeAccountNumber(' 1270 0100-0000 0000 0010 1166 ')).toBe('127001000000000000101166')
  })
})

describe('amounts as text', () => {
  it('reads the way people type them', () => {
    expect(normalizeAmount(' 1 250,50 ')).toBe('1250.50')
  })

  it('at most 2 decimals and 17 digits, like the server', () => {
    expect(AMOUNT_PATTERN.test('250')).toBe(true)
    expect(AMOUNT_PATTERN.test('250.5')).toBe(true)
    expect(AMOUNT_PATTERN.test('250.505')).toBe(false)
    expect(AMOUNT_PATTERN.test('12345678901234567.89')).toBe(true)
    expect(AMOUNT_PATTERN.test('123456789012345678')).toBe(false)
    expect(AMOUNT_PATTERN.test('-5')).toBe(false)
  })

  it('in cents, exactly, even past what a JS number holds', () => {
    expect(toCents('250.5')).toBe(25050n)
    expect(toCents('0.10')).toBe(10n)
    expect(toCents('12345678901234567.89')).toBe(1234567890123456789n)
    expect(limitToCents(10000)).toBe(1000000n)
    expect(limitToCents(0.29)).toBe(29n) // 0.29 × 100 is 28.999… in floating point
  })
})
