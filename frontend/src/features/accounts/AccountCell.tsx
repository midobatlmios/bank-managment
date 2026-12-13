import { formatAccountNumber } from '../../format/format'
import { useGetAccountQuery } from './accountsApi'

/** An account's number and masked owner, from the ledger (staff may read any account). Its id until it loads. */
export function AccountCell({ accountId }: { accountId: number }) {
  const { data } = useGetAccountQuery(accountId)
  if (!data) return <>#{accountId}</>
  return (
    <>
      <span style={{ fontFamily: 'monospace', whiteSpace: 'nowrap' }}>{formatAccountNumber(data.accountNumber)}</span>
      <br />
      {data.ownerDisplayName}
    </>
  )
}
