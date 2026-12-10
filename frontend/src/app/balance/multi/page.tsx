import { redirect } from 'next/navigation'

/** Multi-balance is now what the balance page opens with; an old link still gets there. */
export default function MultiBalanceRedirectPage() {
  redirect('/balance')
}
