import { describe, expect, it } from 'vitest'
import { formatAccountNumber, formatCount, formatDate, formatDateTime, formatDay, formatMoney, formatMonth, formatPercent, formatShortDay, formatShortMonth, totalByCurrency } from './format'

// Intl puts a no-break space (U+00A0) between "MAD" and the number, so a line break never
// leaves "MAD" at the end of one line and the amount on the next. The expected texts below
// are written with normal spaces for reading; nb() swaps in the real character.
const nb = (text: string) => text.replace(' ', '\u00a0')

describe('formatMoney', () => {
  it.each([
    [0.1, 'MAD 0.10'], // the classic float trap: 0.1 shows as 0.10, nothing more
    [0.1 + 0.2, 'MAD 0.30'], // 0.30000000000000004 on screen would be a bug
    [20, 'MAD 20.00'], // the API sends 20.00 as the JSON number 20
    [1234567.5, 'MAD 1,234,567.50'], // thousands separators
    [-1234.5, '-MAD 1,234.50'], // negative amounts keep their sign
    [-0.1, '-MAD 0.10'],
    [-0, 'MAD 0.00'], // no "-MAD 0.00" after a calculation lands on minus zero
    [0, 'MAD 0.00'],
  ])('%s → %s', (amount, expected) => {
    expect(formatMoney(amount, 'MAD')).toBe(nb(expected))
  })

  it('keeps every digit of a decimal string, past what a number can hold', () => {
    expect(formatMoney('12345678901234567.89', 'MAD')).toBe(nb('MAD 12,345,678,901,234,567.89'))
    expect(formatMoney('-0.10', 'MAD')).toBe(nb('-MAD 0.10'))
  })

  it('the space after the currency code really is a no-break space', () => {
    expect(formatMoney(5, 'MAD')).toBe('MAD\u00a05.00')
  })

  it('uses the account currency', () => {
    expect(formatMoney(1000, 'EUR')).toBe('€1,000.00')
    expect(formatMoney(1000, 'USD')).toBe('US$1,000.00')
  })
})

describe('months of a chart', () => {
  it.each([
    ['2026-12', 'December 2026', 'Dec'],
    ['2027-01', 'January 2027', 'Jan'], // the 1st, read in any other zone, could be December
  ])('%s → %s, %s', (month, long, short) => {
    expect(formatMonth(month)).toBe(long)
    expect(formatShortMonth(month)).toBe(short)
  })
})

describe('dates in Casablanca time', () => {
  it('this computer is in a far zone, so the tests prove the zone comes from the code', () => {
    // vite.config.ts sets TZ=Pacific/Kiritimati (UTC+14) for every test.
    expect(Intl.DateTimeFormat().resolvedOptions().timeZone).toBe('Pacific/Kiritimati')
  })

  it('around midnight in summer (UTC+1 then), 23:30 UTC is already the next day', () => {
    expect(formatDateTime('2026-06-30T23:30:00Z')).toBe('1 Jul 2026, 00:30')
    expect(formatDate('2026-06-30T23:30:00Z')).toBe('1 Jul 2026')
  })

  it('since 2026-09-20 Morocco stays on UTC+0, so 23:30 UTC is still the same day', () => {
    expect(formatDateTime('2026-12-11T23:30:00Z')).toBe('11 Dec 2026, 23:30')
    expect(formatDate('2026-12-11T23:30:00Z')).toBe('11 Dec 2026')
  })

  it('the last summer-time night: 19 Sept at 23:30 UTC was 20 Sept 00:30', () => {
    expect(formatDateTime('2026-09-19T23:30:00Z')).toBe('20 Sept 2026, 00:30')
  })

  it('midnight itself shows as 00:00', () => {
    expect(formatDateTime('2026-12-12T00:00:00Z')).toBe('12 Dec 2026, 00:00')
  })
})

describe('formatDay', () => {
  // A day, not an instant: the same day whatever the zone (the tests run at UTC+14, where
  // reading "1990-05-14" as local midnight and writing it in UTC would give the 13th).
  it('shows a calendar day as that same day', () => {
    expect(formatDay('1990-05-14')).toBe('14 May 1990')
    expect(formatDay('2008-02-29')).toBe('29 February 2008')
    expect(formatDay('2000-01-01')).toBe('1 January 2000')
  })
})

describe('formatAccountNumber', () => {
  it('groups by 4, with no space at the end', () => {
    expect(formatAccountNumber('127001000000000000101166')).toBe('1270 0100 0000 0000 0010 1166')
    expect(formatAccountNumber('12345')).toBe('1234 5')
  })
})

describe('totalByCurrency', () => {
  it('adds exactly, in cents: 0.10 + 0.20 is 0.30, not 0.30000000000000004', () => {
    expect(totalByCurrency([{ amount: 0.1, currency: 'MAD' }, { amount: 0.2, currency: 'MAD' }])).toEqual([{ currency: 'MAD', total: '0.30' }])
  })

  it('keeps cents on big balances and handles an overdrawn account', () => {
    const total = totalByCurrency([
      { amount: 98765432.19, currency: 'MAD' },
      { amount: -250.5, currency: 'MAD' },
      { amount: 0, currency: 'MAD' },
    ])
    expect(total).toEqual([{ currency: 'MAD', total: '98765181.69' }])
  })

  it('a negative total under one dirham keeps its minus', () => {
    expect(totalByCurrency([{ amount: -0.05, currency: 'MAD' }])).toEqual([{ currency: 'MAD', total: '-0.05' }])
  })

  it('never adds two currencies together', () => {
    expect(totalByCurrency([{ amount: 10, currency: 'MAD' }, { amount: 5, currency: 'EUR' }, { amount: 1.5, currency: 'MAD' }])).toEqual([
      { currency: 'MAD', total: '11.50' },
      { currency: 'EUR', total: '5.00' },
    ])
  })
})

describe('formatCount and formatPercent', () => {
  it('writes thousands with a comma, and a share as a percentage with at most one decimal', () => {
    expect(formatCount(15513)).toBe('15,513')
    expect(formatPercent(0.1254)).toBe('12.5%')
    expect(formatPercent(0)).toBe('0%')
  })
})

describe('formatShortDay', () => {
  it('writes the day itself, whatever the zone', () => {
    expect(formatShortDay('2026-12-02')).toBe('2 Dec') // (en-GB writes September as "Sept")
  })
})
