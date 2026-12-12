// Amounts typed by the user stay strings until the server: "0.10" is sent as "0.10", never
// through a JS number. Comparisons are done in whole cents with BigInt, which is exact.

/** "1 250,5" → "1250.5": spaces dropped, a decimal comma accepted (common in Morocco). */
export function normalizeAmount(typed: string): string {
  return typed.trim().replace(/\s/g, '').replace(',', '.')
}

/** At most 17 digits before the point and 2 after (the server's @Digits(17, 2)). */
export const AMOUNT_PATTERN = /^\d{1,17}(\.\d{1,2})?$/

/** "250.5" → 25050n. Only for strings that match AMOUNT_PATTERN. */
export function toCents(amount: string): bigint {
  const [whole, fraction = ''] = amount.split('.')
  return BigInt(whole) * 100n + BigInt(fraction.padEnd(2, '0'))
}

/** A limit from the API (a JSON number with 2 decimals) in cents. */
export function limitToCents(limit: number): bigint {
  return BigInt(Math.round(limit * 100))
}
