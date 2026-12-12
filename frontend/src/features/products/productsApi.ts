import { baseApi } from '../../api/baseApi'

// What GET /api/products returns (ProductResponse in the ledger service).
// Amounts arrive as JSON numbers. They are only shown here, never added up: any sum of money
// stays on the server, where it is a BigDecimal (DESIGN §3, rule 6).
export interface Product {
  id: number
  code: string
  name: string
  monthlyFee: number
  annualInterestRate: number
  defaultOverdraftLimit: number
  defaultDailyTransferLimit: number
  defaultPerTransferLimit: number
  maxAccountsPerUser: number
  active: boolean
  createdAt: string
  updatedAt: string
}

export const productsApi = baseApi.injectEndpoints({
  endpoints: (build) => ({
    // Public: the gateway lets it through without a login.
    getProducts: build.query<Product[], void>({
      query: () => '/api/products',
    }),
  }),
})

// RTK Query writes the hook for us: it fetches on first use, caches the answer, and gives
// { data, isLoading, isError } to the screen.
export const { useGetProductsQuery } = productsApi
