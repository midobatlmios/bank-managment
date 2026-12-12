import { http, HttpResponse } from 'msw'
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
