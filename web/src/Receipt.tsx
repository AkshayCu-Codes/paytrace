import type { ReactNode } from 'react'
import { longDate, money, period, type Payout, type Status } from './api'

export const labels: Record<Status, string> = { MATCHED: 'Correct', SHORT: 'Too little', OVER: 'Too much', MISSING: 'Missing', PENDING: 'On its way' }

export const sampleReceipt: Payout = {
  from: '2026-12-08', to: '2026-12-08', currency: 'EUR', paymentsCents: 39530, refundsCents: 1850, chargebacksCents: 0, feesCents: 670, dueCents: 37010,
  receivedCents: 35160, differenceCents: -1850, status: 'SHORT', depositDates: ['2026-12-09'], message: null,
  result: { status: 'CONFIRMED', cause: 'REFUND_TAKEN_TWICE', explanation: 'The difference equals a refund of €18.50. It looks as if it was taken from you twice.', evidence: [] },
}

const kinds = { PAYMENT: 'Sale', REFUND: 'Refund', CHARGEBACK: 'Chargeback', PAYOUT: 'Deposit' }

/** One payout, set out like a till receipt. */
export function Receipt({ payout: p, children }: { payout: Payout; children?: ReactNode }) {
  const cash = (cents: number) => money(cents, p.currency)
  const wrong = p.differenceCents !== 0 && p.status !== 'PENDING'
  return (
    <article className={`receipt ${p.status.toLowerCase()}`} aria-label={`Payout for ${period(p.from, p.to)}`}>
      <header>
        <strong>Sales on {period(p.from, p.to)}</strong>
        <span className="stamp">{labels[p.status]}</span>
      </header>
      <dl>
        <div><dt>Card sales</dt><dd>{cash(p.paymentsCents)}</dd></div>
        {p.refundsCents > 0 && <div><dt>Refunds</dt><dd>-{cash(p.refundsCents)}</dd></div>}
        {p.chargebacksCents > 0 && <div><dt>Chargebacks</dt><dd>-{cash(p.chargebacksCents)}</dd></div>}
        <div><dt>Provider fees</dt><dd>-{cash(p.feesCents)}</dd></div>
        <div className="sum"><dt>Should have paid</dt><dd>{cash(p.dueCents)}</dd></div>
        <div><dt>Arrived{p.depositDates.length > 0 && ` ${p.depositDates.map(longDate).join(' and ')}`}</dt><dd>{cash(p.receivedCents)}</dd></div>
        {wrong && <div className="sum gap"><dt>{p.differenceCents < 0 ? 'Short by' : 'Over by'}</dt><dd>{cash(Math.abs(p.differenceCents))}</dd></div>}
      </dl>
      <p>{p.result.explanation}</p>
      {p.result.evidence.length > 0 && (
        <ul className="evidence">
          {p.result.evidence.map(e => (
            <li key={e.eventId}><span>{kinds[e.type]}, {longDate(e.businessDate)}{e.reference && <small>{e.reference}</small>}</span><span>{cash(e.amountCents)}</span></li>
          ))}
        </ul>
      )}
      {children}
    </article>
  )
}
