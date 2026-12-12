import { z } from 'zod'

// The server's password rules (PasswordRules in auth-service, DESIGN §7), checked in the
// browser too, so the user hears about a mistake at once. The server still checks them all:
// these only save a round trip, they protect nothing.
// Shared by change password (7.8), signup (7.9) and reset (7.10).
export const newPasswordRule = z
  .string()
  .min(10, 'At least 10 characters.')
  // BCrypt reads at most 72 bytes. An accented letter is 2 bytes in UTF-8, so count bytes,
  // not characters, like the server does (FitsBcrypt).
  .refine((value) => new TextEncoder().encode(value).length <= 72, 'Too long (at most 72 bytes; accented letters and symbols count double or more).')
  .regex(/\p{Lu}/u, 'Add an upper-case letter.')
  .regex(/\p{Ll}/u, 'Add a lower-case letter.')
  .regex(/\d/, 'Add a digit.')
