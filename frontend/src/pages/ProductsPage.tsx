import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import Typography from '@mui/material/Typography'
import { useGetProductsQuery, type Product } from '../features/products/productsApi'
import { formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { LoadingState } from '../ui/LoadingState'
import { EmptyState } from '../ui/EmptyState'

// The account types a customer can open. Public: no login needed.
export function ProductsPage() {
  const { data: products, isLoading, isError } = useGetProductsQuery()

  return (
    <>
      <PageHeader title="Products" help="The accounts you can open with the bank, and what each costs." />
      {isLoading && <LoadingState label="Loading products" rows={2} rowHeight={120} />}
      {/* What went wrong is in the snackbar (shown by errorMiddleware); this only says why
          the page is empty. role="status": a quiet note, not a second alarm. */}
      {isError && (
        <Alert severity="info" role="status">
          The products could not be loaded.
        </Alert>
      )}
      {products && products.length === 0 && <EmptyState text="No products are offered right now." />}
      {products && products.length > 0 && (
        <Box
          component="ul"
          aria-label="Products"
          sx={{ listStyle: 'none', p: 0, m: 0, display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: 'repeat(2, 1fr)' } }}
        >
          {products.map((product) => (
            <Box component="li" key={product.id}>
              <ProductCard product={product} />
            </Box>
          ))}
        </Box>
      )}
    </>
  )
}

function ProductCard({ product }: { product: Product }) {
  return (
    <Card variant="outlined" sx={{ height: '100%' }}>
      <CardContent>
        <Typography variant="h6" component="h2">
          {product.name}
        </Typography>
        <Typography variant="body2" color="text.secondary" gutterBottom>
          {product.code}
        </Typography>
        <Box component="dl" sx={{ display: 'grid', gridTemplateColumns: 'auto 1fr', columnGap: 2, rowGap: 0.5, m: 0 }}>
          <Fact label="Monthly fee" value={amount(product.monthlyFee)} />
          <Fact label="Interest" value={`${product.annualInterestRate} % a year`} />
          <Fact label="Overdraft" value={amount(product.defaultOverdraftLimit)} />
          <Fact label="Per transfer" value={amount(product.defaultPerTransferLimit)} />
          <Fact label="Per day" value={amount(product.defaultDailyTransferLimit)} />
          <Fact label="Accounts per customer" value={String(product.maxAccountsPerUser)} />
        </Box>
      </CardContent>
    </Card>
  )
}

function Fact({ label, value }: { label: string; value: string }) {
  return (
    <>
      <Typography component="dt" variant="body2" color="text.secondary">
        {label}
      </Typography>
      <Typography component="dd" variant="body2" sx={{ m: 0 }}>
        {value}
      </Typography>
    </>
  )
}

// Products carry no currency of their own: the bank opens accounts in dirhams only
// (multi-currency is out of scope, DESIGN §1 and §20).
const PRODUCT_CURRENCY = 'MAD'

function amount(value: number) {
  return formatMoney(value, PRODUCT_CURRENCY)
}
