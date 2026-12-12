// How the app writes money and dates (DESIGN §15, §3 rule 7). Every screen uses these, so a
// change of style happens here once.

// English words, with the day first and a 24-hour clock, as people write dates in Morocco.
const LOCALE = 'en-GB'

// Business time is Casablanca time, whatever the computer's own zone is (§3 rule 7): a
// customer abroad still sees the bank's day. The server sends instants in UTC.
export const BANK_TIME_ZONE = 'Africa/Casablanca'

// Building an Intl formatter is slow compared to using one, so keep one per currency.
const moneyFormats = new Map<string, Intl.NumberFormat>()

/**
 * "MAD 1,234.50". The amount may be a number (how the API sends it) or a decimal string;
 * a string keeps every digit exactly, however large.
 */
export function formatMoney(amount: number | string, currency: string): string {
  let format = moneyFormats.get(currency)
  if (!format) {
    format = new Intl.NumberFormat(LOCALE, {
      style: 'currency',
      currency,
      // Always 2 decimals: 20 becomes 20.00, like DECIMAL(19,2) on the server.
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
      // A minus only for a real negative amount: never "-MAD 0.00".
      signDisplay: 'negative',
    })
    moneyFormats.set(currency, format)
  }
  // Intl accepts decimal strings too ("1234.50"); the DOM type only lists number and bigint.
  return format.format(amount as number)
}

const dateTimeFormat = new Intl.DateTimeFormat(LOCALE, {
  timeZone: BANK_TIME_ZONE,
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23', // 00:30, not 24:30 or 12:30 am
})

const dateFormat = new Intl.DateTimeFormat(LOCALE, {
  timeZone: BANK_TIME_ZONE,
  day: 'numeric',
  month: 'short',
  year: 'numeric',
})

/** "1 Jul 2026, 00:30", in Casablanca time. Takes the API's ISO instant ("...Z"). */
export function formatDateTime(instant: string): string {
  return dateTimeFormat.format(new Date(instant))
}

/** "1 Jul 2026": the Casablanca day of that instant. */
export function formatDate(instant: string): string {
  return dateFormat.format(new Date(instant))
}

// A calendar day with no time (a date of birth, "1990-05-14"), shown as that same day.
// Read as UTC midnight and written in UTC, so no zone can move it to the day before.
const dayFormat = new Intl.DateTimeFormat(LOCALE, { timeZone: 'UTC', day: 'numeric', month: 'long', year: 'numeric' })

/** "14 May 1990" from "1990-05-14": a day, not an instant (no time zone applies). */
export function formatDay(day: string): string {
  return dayFormat.format(new Date(`${day}T00:00:00Z`))
}

// en-CA writes dates as YYYY-MM-DD, the format of <input type="date"> and of the API.
const isoDayFormat = new Intl.DateTimeFormat('en-CA', { timeZone: BANK_TIME_ZONE, year: 'numeric', month: '2-digit', day: '2-digit' })

/** Today's date in Casablanca, as "YYYY-MM-DD" (the bank's day, §3 rule 7). */
export function bankToday(now: Date = new Date()): string {
  return isoDayFormat.format(now)
}

// An account number in groups of 4 ("0077 8000 ..."): easier to read out or compare.
export function formatAccountNumber(accountNumber: string): string {
  return accountNumber.replace(/(.{4})(?=.)/g, '$1 ')
}
