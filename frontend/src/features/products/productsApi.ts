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

// What an admin sends to create or change a product (ProductRequest). Amounts are the typed
// strings ("50.00"), never JS numbers, so "0.10" stays "0.10" on the way.
export interface ProductInput {
  code: string
  name: string
  monthlyFee: string
  annualInterestRate: string
  defaultOverdraftLimit: string
  defaultDailyTransferLimit: string
  defaultPerTransferLimit: string
  maxAccountsPerUser: number
  active: boolean
}

// Tag 'Products': an admin's change fetches the list again, for every screen that shows it.
const api = baseApi.enhanceEndpoints({ addTagTypes: ['Products'] })

export const productsApi = api.injectEndpoints({
  endpoints: (build) => ({
    // Public: the gateway lets it through without a login. Active products only.
    getProducts: build.query<Product[], void>({
      query: () => '/api/products',
      providesTags: ['Products'],
    }),
    // ADMIN: the inactive products too, for the products admin page. A query of its own, so the
    // two lists never share a cache entry: customers' screens keep seeing active ones only.
    getAllProducts: build.query<Product[], void>({
      query: () => '/api/products?includeInactive=true',
      providesTags: ['Products'],
    }),
    // ADMIN. 409 when the code is taken. The defaults apply to accounts opened afterwards;
    // existing accounts keep their own limits (an admin changes those per account, 7.28).
    createProduct: build.mutation<Product, ProductInput>({
      query: (body) => ({ url: '/api/products', method: 'POST', body }),
      invalidatesTags: ['Products'],
    }),
    updateProduct: build.mutation<Product, { id: number; product: ProductInput }>({
      query: ({ id, product }) => ({ url: `/api/products/${id}`, method: 'PUT', body: product }),
      invalidatesTags: ['Products'],
    }),
    // ADMIN. No new accounts of this product; the open ones stay as they are.
    deactivateProduct: build.mutation<Product, number>({
      query: (id) => ({ url: `/api/products/${id}/deactivate`, method: 'PUT' }),
      invalidatesTags: ['Products'],
    }),
    // ADMIN. Offered again, with the fees and limits it had.
    activateProduct: build.mutation<Product, number>({
      query: (id) => ({ url: `/api/products/${id}/activate`, method: 'PUT' }),
      invalidatesTags: ['Products'],
    }),
  }),
})

// RTK Query writes the hook for us: it fetches on first use, caches the answer, and gives
// { data, isLoading, isError } to the screen.
export const {
  useGetProductsQuery,
  useGetAllProductsQuery,
  useCreateProductMutation,
  useUpdateProductMutation,
  useDeactivateProductMutation,
  useActivateProductMutation,
} = productsApi
