import { http, HttpResponse } from 'msw'
import type { AuthResponse, User } from '../features/auth/authSlice'
import type { Product } from '../features/products/productsApi'

// Sample data shaped like the real API answers, shared by the tests.
export const sampleProducts: Product[] = [
  {
    id: 1,
    code: 'CURRENT',
    name: 'Current account',
    monthlyFee: 10,
    annualInterestRate: 0,
    defaultOverdraftLimit: 1000,
    defaultDailyTransferLimit: 20000,
    defaultPerTransferLimit: 10000,
    maxAccountsPerUser: 3,
    active: true,
    createdAt: '2026-11-20T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z',
  },
  {
    id: 2,
    code: 'SAVINGS',
    name: 'Savings account',
    monthlyFee: 0,
    annualInterestRate: 1.5,
    defaultOverdraftLimit: 0,
    defaultDailyTransferLimit: 5000,
    defaultPerTransferLimit: 5000,
    maxAccountsPerUser: 1,
    active: true,
    createdAt: '2026-11-20T10:00:00Z',
    updatedAt: '2026-11-20T10:00:00Z',
  },
]

// GET /api/products answering with these products (the sample list by default).
export const productsHandler = (products: Product[] = sampleProducts) =>
  http.get('/api/products', () => HttpResponse.json(products))

export const sampleCustomer: User = {
  id: 7,
  email: 'amina.benali@example.com',
  firstName: 'Amina',
  lastName: 'Benali',
  role: 'CUSTOMER',
  kycStatus: 'VERIFIED',
  language: 'FR',
  mustChangePassword: false,
}

// A made-up token: the tests only follow it, nothing checks its signature.
export const sampleToken = 'eyJhbGciOiJSUzI1NiJ9.test-access-token.signature'

export function authResponse(user: Partial<User> = {}): AuthResponse {
  return { accessToken: sampleToken, tokenType: 'Bearer', expiresAt: '2026-12-12T10:10:00Z', user: { ...sampleCustomer, ...user } }
}

// POST /auth/login answering with a session, like auth-service (body + refresh cookie).
export const loginHandler = (user: Partial<User> = {}) =>
  http.post('/auth/login', () =>
    HttpResponse.json(authResponse(user), {
      headers: { 'Set-Cookie': 'refresh_token=test-refresh; Path=/auth; HttpOnly; SameSite=Strict' },
    }),
  )
