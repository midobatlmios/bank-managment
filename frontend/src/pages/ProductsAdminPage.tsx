import Alert from '@mui/material/Alert'
import Button from '@mui/material/Button'
import Chip from '@mui/material/Chip'
import Dialog from '@mui/material/Dialog'
import DialogActions from '@mui/material/DialogActions'
import DialogContent from '@mui/material/DialogContent'
import DialogTitle from '@mui/material/DialogTitle'
import Stack from '@mui/material/Stack'
import TableCell from '@mui/material/TableCell'
import TableRow from '@mui/material/TableRow'
import TextField from '@mui/material/TextField'
import Typography from '@mui/material/Typography'
import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { reportError } from '../api/reportError'
import { useAppDispatch } from '../app/hooks'
import { showSnackbar } from '../app/snackbarSlice'
import {
  useActivateProductMutation,
  useCreateProductMutation,
  useDeactivateProductMutation,
  useGetAllProductsQuery,
  useUpdateProductMutation,
  type Product,
  type ProductInput,
} from '../features/products/productsApi'
import { AMOUNT_PATTERN, normalizeAmount, toCents } from '../features/transfers/amount'
import { formatMoney } from '../format/format'
import { PageHeader } from '../ui/PageHeader'
import { ResponsiveTable } from '../ui/ResponsiveTable'
import { LoadingState } from '../ui/LoadingState'

/** The form keeps every box as typed text; maxAccountsPerUser too, until it is sent. */
type ProductForm = Omit<ProductInput, 'maxAccountsPerUser' | 'active'> & { maxAccountsPerUser: string }
type MoneyField = 'monthlyFee' | 'defaultOverdraftLimit' | 'defaultDailyTransferLimit' | 'defaultPerTransferLimit'

const MONEY_FIELDS: { name: MoneyField; label: string }[] = [
  { name: 'monthlyFee', label: 'Monthly fee' },
  { name: 'defaultPerTransferLimit', label: 'Per transfer limit' },
  { name: 'defaultDailyTransferLimit', label: 'Daily limit' },
  { name: 'defaultOverdraftLimit', label: 'Overdraft limit' },
]
/** ProductRequest: up to 100.00 %, 2 decimals. */
const RATE_PATTERN = /^\d{1,3}(\.\d{1,2})?$/

// /back-office/products (task 7.29), ADMIN only. The list has the inactive products too
// (task 7B.13), marked, with Reactivate; customers only see the active ones. A product's limits are the defaults of
// accounts opened afterwards: changing them does not touch accounts already open.
export function ProductsAdminPage() {
  const { data: products, isLoading, isError } = useGetAllProductsQuery()
  const [editing, setEditing] = useState<Product | 'new' | null>(null)
  const [deactivating, setDeactivating] = useState<Product | null>(null)

  return (
    <>
      <PageHeader
        title="Products"
        help="The products customers can open. Limits here are the starting limits of new accounts; an account already open keeps its own."
        action={
          <Button variant="contained" onClick={() => setEditing('new')}>
            New product
          </Button>
        }
      />
      {isLoading && <LoadingState label="Loading the products" />}
      {isError && <Alert severity="info">The products could not be loaded.</Alert>}
      {products && (
        <ResponsiveTable label="Products" columns={[{ label: 'Product' }, { label: 'Monthly fee', align: 'right' }, { label: 'Interest', align: 'right' }, { label: 'Per transfer', align: 'right' }, { label: 'Per day', align: 'right' }, { label: 'Overdraft', align: 'right' }, { label: 'Per customer', align: 'right' }, { label: '' }]}>
              {products.map((product) => (
                <TableRow key={product.id}>
                  <TableCell>
                    {product.name} {!product.active && <Chip label="Inactive" size="small" />}
                    <Typography variant="body2" color="text.secondary" sx={{ fontFamily: 'monospace' }}>
                      {product.code}
                    </Typography>
                  </TableCell>
                  <TableCell align="right">{formatMoney(product.monthlyFee, 'MAD')}</TableCell>
                  <TableCell align="right">{product.annualInterestRate.toFixed(2)} %</TableCell>
                  <TableCell align="right">{formatMoney(product.defaultPerTransferLimit, 'MAD')}</TableCell>
                  <TableCell align="right">{formatMoney(product.defaultDailyTransferLimit, 'MAD')}</TableCell>
                  <TableCell align="right">{formatMoney(product.defaultOverdraftLimit, 'MAD')}</TableCell>
                  <TableCell align="right">{product.maxAccountsPerUser}</TableCell>
                  <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                    <Button size="small" onClick={() => setEditing(product)} aria-label={`Edit ${product.name}`}>
                      Edit
                    </Button>
                    {product.active ? (
                      <Button size="small" color="warning" onClick={() => setDeactivating(product)} aria-label={`Deactivate ${product.name}`}>
                        Deactivate
                      </Button>
                    ) : (
                      <ReactivateButton product={product} />
                    )}
                  </TableCell>
                </TableRow>
              ))}
            </ResponsiveTable>
      )}
      {editing && <ProductDialog product={editing === 'new' ? null : editing} onClose={() => setEditing(null)} />}
      {deactivating && <DeactivateDialog product={deactivating} onClose={() => setDeactivating(null)} />}
    </>
  )
}

function ProductDialog({ product, onClose }: { product: Product | null; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [create, created] = useCreateProductMutation()
  const [update, updated] = useUpdateProductMutation()
  const busy = created.isLoading || updated.isLoading
  const { register, handleSubmit, setError, formState } = useForm<ProductForm>({
    defaultValues: product
      ? {
          code: product.code,
          name: product.name,
          monthlyFee: product.monthlyFee.toFixed(2),
          annualInterestRate: product.annualInterestRate.toFixed(2),
          defaultOverdraftLimit: product.defaultOverdraftLimit.toFixed(2),
          defaultDailyTransferLimit: product.defaultDailyTransferLimit.toFixed(2),
          defaultPerTransferLimit: product.defaultPerTransferLimit.toFixed(2),
          maxAccountsPerUser: String(product.maxAccountsPerUser),
        }
      : { code: '', name: '', monthlyFee: '0.00', annualInterestRate: '0.00', defaultOverdraftLimit: '0.00', defaultDailyTransferLimit: '', defaultPerTransferLimit: '', maxAccountsPerUser: '1' },
  })
  const { errors } = formState
  const money = { validate: (v: string) => AMOUNT_PATTERN.test(normalizeAmount(v)) || 'A number of 0 or more, with at most 2 decimals.' }

  const onSubmit = handleSubmit(async (values) => {
    const input: ProductInput = {
      code: values.code.trim(),
      name: values.name.trim(),
      monthlyFee: normalizeAmount(values.monthlyFee),
      annualInterestRate: normalizeAmount(values.annualInterestRate),
      defaultOverdraftLimit: normalizeAmount(values.defaultOverdraftLimit),
      defaultDailyTransferLimit: normalizeAmount(values.defaultDailyTransferLimit),
      defaultPerTransferLimit: normalizeAmount(values.defaultPerTransferLimit),
      maxAccountsPerUser: Number(values.maxAccountsPerUser),
      // Editing keeps the state: saving an inactive product must not offer it again by surprise.
      active: product?.active ?? true,
    }
    // The database's own rule (chk_limits): one transfer can't be more than a whole day.
    if (toCents(input.defaultPerTransferLimit) > toCents(input.defaultDailyTransferLimit)) {
      setError('defaultPerTransferLimit', { message: 'Can’t be more than the daily limit.' })
      return
    }
    try {
      if (product) await update({ id: product.id, product: input }).unwrap()
      else await create(input).unwrap()
      dispatch(showSnackbar({ message: product ? 'Product saved.' : `Product ${input.name} created.`, severity: 'success' }))
      onClose()
    } catch (thrown) {
      // A taken code is 409 (no field in the body): shown under the code box.
      const status = (thrown as { status?: unknown }).status
      if (status === 409) setError('code', { message: 'Another product already has this code.' })
      else reportError(dispatch, thrown, { setError, fields: ['code', 'name', 'monthlyFee', 'annualInterestRate', 'defaultOverdraftLimit', 'defaultDailyTransferLimit', 'defaultPerTransferLimit', 'maxAccountsPerUser'] })
    }
  })

  return (
    <Dialog open onClose={busy ? undefined : onClose} aria-labelledby="product-title" fullWidth maxWidth="sm">
      <DialogTitle id="product-title">{product ? `Edit ${product.name}` : 'New product'}</DialogTitle>
      <form onSubmit={onSubmit} noValidate aria-label={product ? 'Edit the product' : 'New product'}>
        <DialogContent sx={{ pt: 0 }}>
          <Stack spacing={2} sx={{ pt: 1 }}>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField
                label="Code"
                {...register('code', {
                  required: 'Required.',
                  maxLength: { value: 30, message: 'At most 30 characters.' },
                  pattern: { value: /^[A-Z][A-Z0-9_]*$/, message: 'Capitals, digits and _, like PREMIUM.' },
                })}
                error={!!errors.code}
                helperText={errors.code?.message ?? 'E.g. PREMIUM'}
                slotProps={{ htmlInput: { style: { fontFamily: 'monospace' } } }}
              />
              <TextField
                label="Name"
                {...register('name', { required: 'Required.', maxLength: { value: 100, message: 'At most 100 characters.' } })}
                error={!!errors.name}
                helperText={errors.name?.message ?? 'What customers read.'}
                fullWidth
              />
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {MONEY_FIELDS.slice(0, 2).map(({ name, label }) => (
                <TextField key={name} label={label} {...register(name, money)} error={!!errors[name]} helperText={errors[name]?.message ?? 'MAD'} fullWidth />
              ))}
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              {MONEY_FIELDS.slice(2).map(({ name, label }) => (
                <TextField key={name} label={label} {...register(name, money)} error={!!errors[name]} helperText={errors[name]?.message ?? 'MAD'} fullWidth />
              ))}
            </Stack>
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
              <TextField
                label="Yearly interest"
                {...register('annualInterestRate', {
                  validate: (v) => (RATE_PATTERN.test(normalizeAmount(v)) && Number(normalizeAmount(v)) <= 100) || 'From 0 to 100, with at most 2 decimals.',
                })}
                error={!!errors.annualInterestRate}
                helperText={errors.annualInterestRate?.message ?? '% per year, on positive balances'}
                fullWidth
              />
              <TextField
                label="Accounts per customer"
                {...register('maxAccountsPerUser', {
                  validate: (v) => (/^\d{1,3}$/.test(v.trim()) && Number(v) >= 1 && Number(v) <= 100) || 'A whole number from 1 to 100.',
                })}
                error={!!errors.maxAccountsPerUser}
                helperText={errors.maxAccountsPerUser?.message ?? 'How many of this product one customer may open.'}
                fullWidth
              />
            </Stack>
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button type="submit" variant="contained" disabled={busy}>
            {busy ? 'Saving…' : product ? 'Save' : 'Create'}
          </Button>
        </DialogActions>
      </form>
    </Dialog>
  )
}

// No "are you sure?": nothing is lost, and Deactivate undoes it.
function ReactivateButton({ product }: { product: Product }) {
  const dispatch = useAppDispatch()
  const [activate, { isLoading }] = useActivateProductMutation()

  async function onClick() {
    try {
      await activate(product.id).unwrap()
      dispatch(showSnackbar({ message: `${product.name} is offered again.`, severity: 'success' }))
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Button size="small" onClick={onClick} disabled={isLoading} aria-label={`Reactivate ${product.name}`}>
      Reactivate
    </Button>
  )
}

function DeactivateDialog({ product, onClose }: { product: Product; onClose: () => void }) {
  const dispatch = useAppDispatch()
  const [deactivate, { isLoading }] = useDeactivateProductMutation()

  async function onConfirm() {
    try {
      await deactivate(product.id).unwrap()
      dispatch(showSnackbar({ message: `${product.name} is no longer offered.`, severity: 'success' }))
      onClose()
    } catch (thrown) {
      reportError(dispatch, thrown)
    }
  }

  return (
    <Dialog open onClose={isLoading ? undefined : onClose} aria-labelledby="deactivate-title" fullWidth maxWidth="xs">
      <DialogTitle id="deactivate-title">Deactivate {product.name}?</DialogTitle>
      <DialogContent>
        <Typography>Customers can’t open new {product.name} accounts. Accounts already open stay as they are. You can reactivate it later from this list.</Typography>
      </DialogContent>
      <DialogActions>
        <Button onClick={onClose} disabled={isLoading}>
          Cancel
        </Button>
        <Button variant="contained" color="warning" onClick={onConfirm} disabled={isLoading}>
          Deactivate
        </Button>
      </DialogActions>
    </Dialog>
  )
}
