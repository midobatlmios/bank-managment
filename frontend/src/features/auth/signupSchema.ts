import { z } from 'zod'
import { bankToday } from '../../format/format'
import { newPasswordRule } from './passwordRules'

// The day someone turns `years` old, like Java's LocalDate.plusYears: born on 29 February,
// you turn 18 on 28 February in a year without that day. Dates are "YYYY-MM-DD" strings, so
// no time zone can shift them (a Date object would be midnight in *some* zone).
export function birthdayAt(dateOfBirth: string, years: number): string {
  const [year, month, day] = dateOfBirth.split('-').map(Number)
  const target = year + years
  const leap = (target % 4 === 0 && target % 100 !== 0) || target % 400 === 0
  const safeDay = month === 2 && day === 29 && !leap ? 28 : day
  return `${String(target).padStart(4, '0')}-${String(month).padStart(2, '0')}-${String(safeDay).padStart(2, '0')}`
}

/** At least 18 on the bank's day (Casablanca), like the server's @Adult rule. */
export function isAdult(dateOfBirth: string, today: string = bankToday()): boolean {
  // "YYYY-MM-DD" strings sort like the dates they write, so <= compares dates.
  return birthdayAt(dateOfBirth, 18) <= today
}

// The details a person can also change later, on their profile (task 7B.14). The server has the
// same rules for them in SignupRequest and UpdateProfileRequest (DESIGN §7 Validation), so both
// forms share these: a rule changed here changes in both.
export const personalDetailsSchema = z.object({
  firstName: z.string().trim().min(2, 'At least 2 characters.').max(50, 'At most 50 characters.'),
  lastName: z.string().trim().min(2, 'At least 2 characters.').max(50, 'At most 50 characters.'),
  // E.164: "+", a country code not starting with 0, at most 15 digits in all.
  phone: z.string().trim().regex(/^\+[1-9]\d{1,14}$/, 'Use the international format, e.g. +212612345678.'),
  dateOfBirth: z
    .string()
    .regex(/^\d{4}-\d{2}-\d{2}$/, 'Enter your date of birth.')
    .refine((value) => isAdult(value), 'You must be at least 18 years old.'),
  language: z.enum(['FR', 'EN']),
})

export type PersonalDetailsForm = z.infer<typeof personalDetailsSchema>

/** Every field of the profile form: the server knows them all by these names. */
export const personalDetailsFields = ['firstName', 'lastName', 'phone', 'dateOfBirth', 'language'] as const

// Mirrors SignupRequest in auth-service (DESIGN §7 Validation). The server checks all of it
// again, and also what only it can know (an email already registered → 409 on that field).
export const signupSchema = personalDetailsSchema
  .extend({
    email: z.string().trim().min(1, 'Enter your email.').max(150, 'At most 150 characters.').pipe(z.email('Enter a valid email.')),
    nationalId: z.string().trim().regex(/^[A-Za-z0-9]{6,12}$/, '6 to 12 letters or digits.'),
    password: newPasswordRule,
    confirmPassword: z.string(),
  })
  .refine((v) => v.confirmPassword === v.password, { path: ['confirmPassword'], message: 'The two passwords are not the same.' })

export type SignupForm = z.infer<typeof signupSchema>

/** The form's fields that the server knows (confirmPassword stays in the browser). */
export const signupServerFields = [...personalDetailsFields, 'email', 'nationalId', 'password'] as const
