import { type FormEvent, useState } from 'react'
import { ask, investigate, longDate, money, period, type Overview, type Payout, type Totals } from './api'
import { labels, Receipt } from './Receipt'

const idOf = (p: Payout) => `${p.to} ${p.currency}`

export default function Dashboard({ shop, overview }: { shop: string; overview: Overview }) {
  const problems = overview.settlements.filter(p => p.message)
  const [onlyProblems, setOnlyProblems] = useState(problems.length > 0)
  const [selected, setSelected] = useState(problems[0] ? idOf(problems[0]) : '')
  // Results found by the AI replace the row they belong to.
  const [solved, setSolved] = useState<Record<string, Payout>>({})
  const rows = (onlyProblems ? problems : overview.settlements).map(p => solved[idOf(p)] ?? p)
  const open = rows.find(p => idOf(p) === selected)

  const noBank = overview.totals.every(t => t.receivedCents === 0) && !overview.unexplainedDeposits.length

  return (
    <main>
      {overview.totals.map(t => <Verdict key={t.currency} totals={t} noBank={noBank} />)}

      <div className="work">
        <section>
          <div className="tabs" role="group" aria-label="Payouts to show">
            <button aria-pressed={onlyProblems} onClick={() => setOnlyProblems(true)}>Problems ({problems.length})</button>
            <button aria-pressed={!onlyProblems} onClick={() => setOnlyProblems(false)}>All payouts ({overview.settlements.length})</button>
          </div>
          {!rows.length && <p>No problems found.</p>}
          <ul className="payouts">
            {rows.map(p => (
              <li key={idOf(p)}>
                <button className={p.status.toLowerCase()} aria-pressed={p === open} onClick={() => setSelected(p === open ? '' : idOf(p))}>
                  <span>{period(p.from, p.to)}</span>
                  <span className="mark">{labels[p.status]}</span>
                  <span className="amount">{p.message ? signed(p) : money(p.dueCents, p.currency)}</span>
                </button>
                {p === open && <div className="inline"><Detail key={idOf(p)} shop={shop} payout={p} onSolved={r => setSolved(s => ({ ...s, [idOf(r)]: r }))} /></div>}
              </li>
            ))}
          </ul>
          {overview.unexplainedDeposits.length > 0 && (
            <details>
              <summary>{overview.unexplainedDeposits.length} deposits with no matching sales</summary>
              <p>You may be missing a sales report for these dates.</p>
              <ul className="evidence">
                {overview.unexplainedDeposits.map(e => <li key={e.eventId}><span>{longDate(e.businessDate)}</span><span>{money(e.amountCents, overview.totals[0]?.currency ?? 'EUR')}</span></li>)}
              </ul>
            </details>
          )}
        </section>
        <Ask shop={shop} />
      </div>
    </main>
  )
}

const signed = (p: Payout) => (p.differenceCents > 0 ? '+' : '') + money(p.differenceCents, p.currency)

function Verdict({ totals: t, noBank }: { totals: Totals; noBank: boolean }) {
  const cash = (cents: number) => money(cents, t.currency)
  return (
    <section className="verdict">
      <h1>
        {noBank ? 'Add your bank statement to see what arrived'
          : t.shortCents > 0 ? <>You look to be owed <em>{cash(t.shortCents)}</em></>
          : t.overCents > 0 ? 'You were paid too much' : 'Everything adds up'}
      </h1>
      {t.overCents > 0 && <p>{cash(t.overCents)} extra was also paid by mistake. Your provider may take it back, so do not spend it.</p>}
      <dl>
        <div><dt>Should have arrived</dt><dd>{cash(t.dueCents - t.pendingCents)}</dd></div>
        <div><dt>Arrived</dt><dd>{cash(t.receivedCents)}</dd></div>
        <div><dt>On its way</dt><dd>{cash(t.pendingCents)}</dd></div>
        <div><dt>Fees you paid</dt><dd>{cash(t.feesCents)}</dd></div>
      </dl>
    </section>
  )
}

function Detail({ shop, payout: p, onSolved }: { shop: string; payout: Payout; onSolved: (p: Payout) => void }) {
  const [message, setMessage] = useState(p.message ?? '')
  const [state, setState] = useState<'idle' | 'searching' | 'unsolved'>('idle')
  const [error, setError] = useState('')
  const [copied, setCopied] = useState(false)

  async function search() {
    setState('searching')
    setError('')
    try {
      const result = await investigate(shop, p)
      setMessage(result.message ?? '')
      setState(result.result.status === 'NEEDS_REVIEW' ? 'unsolved' : 'idle')
      onSolved(result)
    } catch (e) {
      setError((e as Error).message)
      setState('idle')
    }
  }

  async function copy() {
    try {
      await navigator.clipboard.writeText(message)
      setCopied(true)
    } catch {
      setError('Copying is blocked here. Select the text and copy it.')
    }
  }

  return (
    <Receipt payout={p}>
      {p.result.status === 'NEEDS_REVIEW' && (
        state === 'unsolved'
          ? <p>AI looked too, and found nothing that fits the figures.</p>
          : <button className="main" disabled={state === 'searching'} onClick={search}>{state === 'searching' ? 'Searching…' : 'Ask AI to find the cause'}</button>
      )}
      {error && <p className="alert" role="alert">{error}</p>}
      {p.message && (
        <details>
          <summary>Message for your provider</summary>
          <textarea aria-label="Message for your provider" rows={14} value={message} onChange={e => { setMessage(e.target.value); setCopied(false) }} />
          <button onClick={copy}>{copied ? 'Copied' : 'Copy message'}</button>
        </details>
      )}
    </Receipt>
  )
}

const ideas = ['How much did I pay in fees?', 'Which payouts were wrong?', 'What did I sell in the first week?']

function Ask({ shop }: { shop: string }) {
  const [question, setQuestion] = useState('')
  const [reply, setReply] = useState<{ question: string; checked?: boolean; text?: string }>()
  const waiting = !!reply && reply.text === undefined

  async function send(text: string) {
    setReply({ question: text })
    try {
      setReply({ question: text, ...(await ask(shop, text)) })
    } catch (e) {
      setReply({ question: text, checked: false, text: (e as Error).message })
    }
    setQuestion('')
  }

  return (
    <section className="ask">
      <h2>Ask about your money</h2>
      <form onSubmit={(e: FormEvent) => { e.preventDefault(); if (question.trim()) send(question.trim()) }}>
        <input aria-label="Your question" maxLength={500} placeholder="How much did I pay in fees?" value={question} onChange={e => setQuestion(e.target.value)} />
        <button className="main" disabled={waiting || !question.trim()}>Ask</button>
      </form>
      <div className="ideas">{ideas.map(i => <button key={i} className="link" disabled={waiting} onClick={() => send(i)}>{i}</button>)}</div>
      <div aria-live="polite">
        {reply && <p className="asked">{reply.question}</p>}
        {waiting && <p>Looking through your records…</p>}
        {reply?.text && <p>{reply.text}</p>}
        {reply?.checked && <p className="checked">Every amount above was checked against your records.</p>}
      </div>
    </section>
  )
}
