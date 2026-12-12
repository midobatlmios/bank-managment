import { formatDateTime } from '../../format/format'
import type { Transfer, TransferStatus } from './transfersApi'

// Words shared by the send result (7.15), the transfer list and its details (7.16), so the
// same status or code always reads the same.

export const STATUS_LABELS: Record<TransferStatus, string> = {
  COMPLETED: 'Sent',
  ON_HOLD: 'On hold',
  REJECTED: 'Refused',
  FAILED: 'Not sent',
  CANCELLED: 'Cancelled',
  EXPIRED: 'Expired',
}

export const STATUS_COLORS: Record<TransferStatus, 'success' | 'warning' | 'error' | 'default'> = {
  COMPLETED: 'success',
  ON_HOLD: 'warning',
  REJECTED: 'error',
  FAILED: 'error',
  CANCELLED: 'default',
  EXPIRED: 'default',
}

// Why a transfer did not go, in plain words. No money moved for any of them (§8.5 step 7).
// TRANSFER_REJECTED says nothing about why: explaining fraud rules helps people get around them.
export const FAILURE_TEXT: Record<string, string> = {
  TRANSFER_REJECTED: 'The bank did not send this transfer. If you think this is a mistake, please contact the bank.',
  INSUFFICIENT_FUNDS: 'There is not enough money on the account, even with its overdraft.',
  DAILY_LIMIT_EXCEEDED: "This would go over the account's daily transfer limit. Try a smaller amount, or tomorrow.",
  PER_TRANSFER_LIMIT_EXCEEDED: 'This is more than the account allows in one transfer.',
  ACCOUNT_FROZEN: 'This account is frozen and cannot send money right now. Please contact the bank.',
  ACCOUNT_CLOSED: 'This account is closed.',
  ACCOUNT_BUSY: 'The account was busy with another payment. Nothing was sent; you can try again.',
  CANCELLED: 'You cancelled this transfer while it was on hold.',
  EXPIRED: 'The check was not finished within 48 hours, so the transfer was not sent.',
}

/** Why a transfer is on hold, and by when the bank decides. */
export function holdExplanation(transfer: Pick<Transfer, 'holdReason' | 'holdExpiresAt'>) {
  const why =
    transfer.holdReason === 'FRAUD_UNAVAILABLE'
      ? 'Our security check is not available right now. The money has not left your account yet; the transfer is checked again shortly.'
      : 'The bank checks this transfer before sending it. The money has not left your account yet.'
  return transfer.holdExpiresAt ? `${why} A decision comes by ${formatDateTime(transfer.holdExpiresAt)}.` : why
}
