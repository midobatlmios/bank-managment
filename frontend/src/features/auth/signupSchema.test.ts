import { describe, expect, it } from 'vitest'
import { bankToday } from '../../format/format'
import { birthdayAt, isAdult } from './signupSchema'

describe('age rule (like the server: 18 on the bank day in Casablanca)', () => {
  it('turning 18 today is old enough; tomorrow is not', () => {
    expect(isAdult('2008-12-12', '2026-12-12')).toBe(true)
    expect(isAdult('2008-12-13', '2026-12-12')).toBe(false)
  })

  it('born on 29 February: 18 on 28 February when that year has no 29th (like Java plusYears)', () => {
    expect(birthdayAt('2008-02-29', 18)).toBe('2026-02-28')
    expect(isAdult('2008-02-29', '2026-02-28')).toBe(true)
    expect(birthdayAt('2006-02-29', 18)).toBe('2024-02-29') // 2024 is a leap year
  })

  it('"today" is the Casablanca day, not the computer\'s (the tests run at UTC+14)', () => {
    // 2026-12-12 at 11:00 UTC: already 13 December at UTC+14, still the 12th in Casablanca.
    expect(bankToday(new Date('2026-12-12T11:00:00Z'))).toBe('2026-12-12')
    // In summer (UTC+1 then), 23:30 UTC was already the next day in Casablanca.
    expect(bankToday(new Date('2026-06-30T23:30:00Z'))).toBe('2026-07-01')
  })
})
