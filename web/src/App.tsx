import { type FormEvent, useState } from 'react'

type DailyReport = {
  businessDate: string
  currency: string
  paymentsCents: number
  refundsCents: number
  feesCents: number
  expectedPayoutCents: number
  paidOutCents: number
  differenceCents: number
  status: 'BALANCED' | 'UNDERPAID' | 'OVERPAID'
}

type Investigation = { status: 'BALANCED' | 'CONFIRMED' | 'NEEDS_REVIEW'; explanation: string; evidence: { eventId: string }[] }

const money = (cents: number, currency: string) =>
  new Intl.NumberFormat('en-IE', { style: 'currency', currency }).format(cents / 100)

export default function App() {
  const [merchant, setMerchant] = useState('cafe-1')
  const [from, setFrom] = useState('2026-12-01')
  const [to, setTo] = useState('2026-12-31')
  const [days, setDays] = useState<DailyReport[]>()
  const [error, setError] = useState('')
  const [loading, setLoading] = useState(false)
  const [found, setFound] = useState<{ day: DailyReport; result?: Investigation }>()

  async function load(e: FormEvent) {
    e.preventDefault()
    setLoading(true)
    setError('')
    setDays(undefined)
    setFound(undefined)
    try {
      const query = new URLSearchParams({ from, to })
      const response = await fetch(`/api/merchants/${encodeURIComponent(merchant)}/report?${query}`)
      if (!response.ok) throw new Error()
      setDays(await response.json())
    } catch {
      setError('Could not load the report. Check the dates and that the server is running.')
    } finally {
      setLoading(false)
    }
  }

  async function investigate(day: DailyReport) {
    setError('')
    setFound({ day })
    try {
      const query = new URLSearchParams({ date: day.businessDate, currency: day.currency })
      const response = await fetch(`/api/merchants/${encodeURIComponent(merchant)}/investigations?${query}`, { method: 'POST' })
      if (!response.ok) throw new Error()
      const result = await response.json()
      setFound({ day, result })
    } catch {
      setFound(undefined)
      setError('The investigator is not available. Check that the server has Claude credentials.')
    }
  }

  const investigating = !!found && !found.result

  return (
    <main>
      <h1>PayTrace</h1>
      <p>Daily payments, fees and payouts, with any payout that does not add up.</p>
      <form onSubmit={load} onChange={() => setFound(undefined)}>
        <label>Merchant <input required value={merchant} onChange={e => setMerchant(e.target.value)} /></label>
        <label>From <input required type="date" value={from} max={to} onChange={e => setFrom(e.target.value)} /></label>
        <label>To <input required type="date" value={to} min={from} onChange={e => setTo(e.target.value)} /></label>
        <button disabled={loading}>{loading ? 'Loading…' : 'Show report'}</button>
      </form>
      {error && <p role="alert">{error}</p>}
      {days?.length === 0 && <p>No activity for this merchant in these dates.</p>}
      {!!days?.length && (
        <table>
          <thead>
            <tr><th>Date</th><th>Payments</th><th>Refunds</th><th>Fees</th><th>Due</th><th>Paid out</th><th>Difference</th><th>Status</th><th></th></tr>
          </thead>
          <tbody>
            {days.map(d => (
              <tr key={d.businessDate + d.currency}>
                <td>{d.businessDate}</td>
                {[d.paymentsCents, d.refundsCents, d.feesCents, d.expectedPayoutCents, d.paidOutCents, d.differenceCents]
                  .map((cents, i) => <td key={i}>{money(cents, d.currency)}</td>)}
                <td className={d.status.toLowerCase()}>{d.status.toLowerCase()}</td>
                <td>{d.status !== 'BALANCED' && <button disabled={investigating} onClick={() => investigate(d)}>Investigate</button>}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {found && (
        <section aria-live="polite">
          <h2>{found.day.businessDate}: {found.result ? (found.result.status === 'CONFIRMED' ? 'cause confirmed' : 'needs a person to check') : 'investigating…'}</h2>
          {found.result && <p>{found.result.explanation}</p>}
          {!!found.result?.evidence.length && <p>Evidence: {found.result.evidence.map(e => e.eventId).join(', ')}</p>}
        </section>
      )}
    </main>
  )
}
