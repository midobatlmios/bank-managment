import Alert from '@mui/material/Alert'
import Box from '@mui/material/Box'
import Card from '@mui/material/Card'
import CardContent from '@mui/material/CardContent'
import CircularProgress from '@mui/material/CircularProgress'
import Typography from '@mui/material/Typography'
import { useGetProductsQuery, type Product } from '../features/products/productsApi'

// The account types a customer can open. Public: no login needed.
export function ProductsPage() {
  const { data: products, isLoading, isError } = useGetProductsQuery()

  return (
    <>
      <Typography variant="h1" gutterBottom>
        Products
      </Typography>
      {isLoading && <CircularProgress aria-label="Loading products" />}
      {/* A simple message for now; task 7.4 adds one shared way to show errors. */}
      {isError && <Alert severity="error">The products could not be loaded. Please try again later.</Alert>}
      {products && products.length === 0 && <Typography>No products are offered right now.</Typography>}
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

// Two decimals for now. Task 7.5 brings the real money format (Intl.NumberFormat with the
// currency, thousands separators).
function amount(value: number) {
  return value.toFixed(2)
}
