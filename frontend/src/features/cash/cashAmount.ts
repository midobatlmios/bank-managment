import { normalizeAmount, toCents } from '../transfers/amount'

// The cash desk's amount rules (DESIGN §8.4 Cash desk): more than 0, at most 2 decimals, at most
// 1,000,000 (the server's @DecimalMax and @Digits(7, 2) on CashOperationRequest). Checked here
// so the employee hears it at once; the server checks it again.

/** 1,000,000.00 in cents. */
export const MAX_CASH_CENTS = 100_000_000n

/** From 50,000.00 a second person must approve (§8.4 four-eyes rule). */
export const APPROVAL_THRESHOLD_CENTS = 5_000_000n

const CASH_AMOUNT_PATTERN = /^\d{1,7}(\.\d{1,2})?$/

export type CashAmountCheck = { ok: true; amount: string; cents: bigint } | { ok: false; message: string }

/** "1 000,5" → { ok, amount: "1000.5" }, or the reason it can't be sent. */
export function checkCashAmount(typed: string): CashAmountCheck {
  const amount = normalizeAmount(typed)
  if (amount === '') return { ok: false, message: 'Enter the amount.' }
  if (!/^\d+(\.\d+)?$/.test(amount)) return { ok: false, message: 'Enter an amount like 1000 or 1000.50.' }
  if (/\.\d{3,}$/.test(amount)) return { ok: false, message: 'At most 2 decimals.' }
  if (!CASH_AMOUNT_PATTERN.test(amount)) return { ok: false, message: 'At most 1,000,000.00 in one operation.' }
  const cents = toCents(amount)
  if (cents === 0n) return { ok: false, message: 'The amount must be more than 0.' }
  if (cents > MAX_CASH_CENTS) return { ok: false, message: 'At most 1,000,000.00 in one operation.' }
  return { ok: true, amount, cents }
}

export function needsApproval(cents: bigint): boolean {
  return cents >= APPROVAL_THRESHOLD_CENTS
}
