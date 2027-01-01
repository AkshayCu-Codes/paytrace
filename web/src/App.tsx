import { useCallback, useEffect, useState } from 'react'
import { AccountPage, LogIn, Privacy } from './Account'
import { deleteAccount, importFile, loadOverview, loadSession, previewFile, signedOut, startDemo, type Overview, type Session, type Source } from './api'
import Dashboard from './Dashboard'
import Import from './Import'
import { Receipt, sampleReceipt } from './Receipt'

/** The part of the address after "#", so the back button works. */
function usePage() {
  const read = () => location.hash.slice(1)
  const [page, setPage] = useState(read)
  useEffect(() => {
    const change = () => { setPage(read()); scrollTo(0, 0) }
    addEventListener('hashchange', change)
    return () => removeEventListener('hashchange', change)
  }, [])
  return page
}

const go = (page: string) => { location.hash = page }

/** How many days of the bakery to open. Empty means the small café, which is always there. */
type Range = { days: number; label: string; sales: number }

/** The bakery's files are not in Git, so a copy of PayTrace may not have them. */
async function loadRanges(): Promise<Range[]> {
  const response = await fetch('/samples/bakery/ranges.json')
  return response.headers.get('content-type')?.includes('json') && response.ok ? response.json() : []
}

/** The sample goes through the same import as a real shop's files. */
async function addSample(days: string) {
  const name = days ? `bakery/${days}` : 'cafe'
  const files: [string, Source, string][] = [[`${name}-sales.csv`, 'SALES', ''], [`${name}-bank.csv`, 'BANK', 'Harbour Pay']]
  for (const [name, source, provider] of files) {
    const response = await fetch(`/samples/${name}`)
    const file = new File([await response.blob()], name)
    if (!response.ok) throw new Error('The sample could not be opened. Try again.')
    const { mapping } = await previewFile(file, source, provider)
    // Just after a start, rows can take longer than one request waits. Sending them again adds nothing twice.
    let finished = false
    for (let tries = 0; tries < 5 && !finished; tries++) finished = (await importFile(file, source, provider, mapping)).finished
    if (!finished) throw new Error('The sample is taking too long to open. Try again in a minute.')
  }
}

export default function App() {
  const page = usePage()
  const [session, setSession] = useState<Session>()
  const [overview, setOverview] = useState<Overview>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [ranges, setRanges] = useState<Range[]>([])
  const [days, setDays] = useState(() => sessionStorage.getItem('sample') ?? '')

  /** Finds out who is signed in, then loads their results. */
  const refresh = useCallback(async () => {
    setError('')
    try {
      const now = await loadSession()
      setOverview(now.signedIn ? await loadOverview() : undefined)
      setSession(now)
    } catch (e) {
      setError((e as Error).message)
    }
  }, [])

  useEffect(() => {
    refresh()
    loadRanges().then(found => {
      setRanges(found)
      setDays(d => found.some(r => String(r.days) === d) ? d : String(found[0]?.days ?? ''))
    }).catch(() => { /* only the café is offered */ })
    const ended = () => { setSession(s => s && { ...s, signedIn: false, email: null, demo: false }); go('log-in') }
    signedOut.addEventListener('signedOut', ended)
    return () => signedOut.removeEventListener('signedOut', ended)
  }, [refresh])

  async function openSample(next = days) {
    setBusy(true)
    setError('')
    try {
      if (session?.demo) await deleteAccount()
      await startDemo()
      await addSample(next)
      setDays(next)
      sessionStorage.setItem('sample', next)
      await refresh()
      go('')
    } catch (e) {
      await refresh()
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  async function closeSample(next: string) {
    try {
      await deleteAccount()
    } catch (e) {
      return setError((e as Error).message)
    }
    await refresh()
    go(next)
  }

  const enter = async () => { await refresh(); go('') }
  const user = session?.signedIn && !session.demo
  const empty = overview && !overview.settlements.length && !overview.unexplainedDeposits.length

  function content() {
    if (page === 'privacy') return <Privacy />
    if (!session) return error ? null : <main><p>Loading…</p></main>
    if (!user && (page === 'log-in' || page === 'sign-up')) return <LogIn key={page} isNew={page === 'sign-up'} onDone={enter} />
    if (!session.signedIn) return <Landing busy={busy} ai={session.ai} ranges={ranges} days={days} onDays={setDays} onSample={() => openSample()} />
    if (user && page === 'account') return <AccountPage email={session.email!} onChange={enter} />
    if (busy) return <main><p role="status">Opening the sample…</p></main>
    if (!overview) return null
    if (empty || page === 'add') return <Import onDone={enter} />
    return <Dashboard ai={session.ai} overview={overview} />
  }

  return (
    <>
      <header className="bar">
        <a className="logo" href="#">PayTrace</a>
        {session && (
          <nav>
            {session.demo && <>
              {ranges.length > 0 && days
                ? <>
                  <span className="tag">Real bakery sales, simulated payouts</span>
                  <RangeChoice ranges={ranges} days={days} busy={busy} onChange={openSample} />
                </>
                : <span className="tag">Sample café, made-up data</span>}
              <button className="quiet" disabled={busy} onClick={() => closeSample('')}>Close sample</button>
              <button className="main" disabled={busy} onClick={() => closeSample('sign-up')}>Check my own files</button>
            </>}
            {!session.signedIn && <>
              <a className="button quiet" href="#log-in">Log in</a>
              <a className="button" href="#sign-up">Create account</a>
            </>}
            {user && <>
              {!empty && <a className="button quiet" href="#add">Add files</a>}
              <a className="button quiet" href="#account">Account</a>
            </>}
          </nav>
        )}
      </header>
      {error && <p className="alert" role="alert">{error} <button className="link" onClick={refresh}>Try again</button></p>}
      {content()}
      <footer className="bar">
        <span>A personal project by Akshay Channapla Udaya Kumar</span>
        <nav><a href="#privacy">Privacy</a><a href="https://github.com/AkshayCu-Codes/paytrace">Source code</a></nav>
      </footer>
    </>
  )
}

function RangeChoice({ ranges, days, busy, onChange }: { ranges: Range[]; days: string; busy: boolean; onChange: (days: string) => void }) {
  return (
    <label className="range">
      <span>Period</span>
      <select value={days} disabled={busy} onChange={e => onChange(e.target.value)}>
        {ranges.map(r => <option key={r.days} value={r.days}>{r.label}, {r.sales.toLocaleString('en-IE')} card sales</option>)}
      </select>
    </label>
  )
}

function Landing({ busy, ai, ranges, days, onDays, onSample }: {
  busy: boolean; ai: boolean; ranges: Range[]; days: string; onDays: (days: string) => void; onSample: () => void
}) {
  const bakery = ranges.length > 0

  return (
    <main className="landing">
      <section>
        <h1>Did your card provider pay you everything?</h1>
        <p className="lead">
          PayTrace compares your card sales with your bank statement. It shows every payout that is short, late or missing,
          and writes the message to send your provider.
        </p>
        {bakery && <RangeChoice ranges={ranges} days={days} busy={busy} onChange={onDays} />}
        <div className="actions">
          <button className="main" disabled={busy} onClick={onSample}>{busy ? 'Opening…' : bakery ? 'Try it with a real bakery’s sales' : 'Try it with a sample café'}</button>
          <a className="button" href="#sign-up">Check my own files</a>
        </div>
        <p className="note">The sample needs no account.{bakery && ' Its sales are real. The fees, payouts and bank lines are simulated, with a few mistakes to find.'} For your own shop, you need a sales report from your card provider and a bank statement, both as CSV files.</p>
      </section>
      <Receipt payout={sampleReceipt} />
      <section className="points">
        <div>
          <h2>Reads any provider’s file</h2>
          <p>Familiar columns are matched straight away. {ai ? 'AI reads the rest from the column names, and never sees your customers’ details.' : 'For any others, you choose what each one holds and see the result first.'}</p>
        </div>
        <div>
          <h2>Finds the reason</h2>
          <p>A missed sale, a refund taken twice, a payout that never came. {ai && 'When several sales are mixed up, AI searches for the combination.'}</p>
        </div>
        <div>
          <h2>Checks its own work</h2>
          <p>PayTrace only shows a cause if the figures add up to the cent. If nothing fits, it says so.</p>
        </div>
      </section>
    </main>
  )
}
