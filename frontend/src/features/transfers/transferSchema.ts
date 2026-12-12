import { z } from 'zod'
import type { Account } from '../accounts/accountsApi'
import { hasValidCheckKey, isAccountNumberShape, normalizeAccountNumber } from './accountNumber'
import { AMOUNT_PATTERN, limitToCents, normalizeAmount, toCents } from './amount'

// The transfer form's rules, mirroring TransferRequest and the read-only checks of §8.5.
// They make the form helpful; the server still checks everything again.
// Built per render because one rule depends on the chosen account (its per-transfer limit).
export function transferSchema(accounts: Account[]) {
  return z
    .object({
      fromAccountId: z.string().min(1, 'Choose the account to pay from.'),
      toAccountNumber: z
        .string()
        .transform(normalizeAccountNumber)
        .refine(isAccountNumberShape, 'Enter the 24 digits of the account number.')
        .refine(hasValidCheckKey, 'This number has a typo: its last two digits (the check key) do not match.'),
      amount: z
        .string()
        .transform(normalizeAmount)
        .refine((a) => a !== '', 'Enter an amount.')
        .refine((a) => a === '' || AMOUNT_PATTERN.test(a), 'Enter an amount like 250 or 250.50 (at most 2 decimals).')
        .refine((a) => !AMOUNT_PATTERN.test(a) || toCents(a) > 0n, 'The amount must be more than 0.'),
      description: z.string().trim().max(140, 'At most 140 characters.'),
    })
    .superRefine((form, ctx) => {
      const from = accounts.find((a) => String(a.id) === form.fromAccountId)
      if (!from) return
      if (form.toAccountNumber === from.accountNumber) {
        ctx.addIssue({ code: 'custom', path: ['toAccountNumber'], message: 'This is the account you are paying from. Choose another one.' })
      }
      // A plain comparison, no sum: the server's own first check (422 PER_TRANSFER_LIMIT_EXCEEDED).
      if (AMOUNT_PATTERN.test(form.amount) && toCents(form.amount) > limitToCents(from.perTransferLimit)) {
        ctx.addIssue({ code: 'custom', path: ['amount'], message: 'More than this account allows in one transfer (see its limits).' })
      }
    })
}

export type TransferFormInput = z.input<ReturnType<typeof transferSchema>>
export type TransferFormValues = z.output<ReturnType<typeof transferSchema>>
