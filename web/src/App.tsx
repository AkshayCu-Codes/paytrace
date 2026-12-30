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

/** The sample goes through the same import as a real shop's files. */
async function addSample() {
  const files: [string, Source, string][] = [['cafe-sales.csv', 'SALES', ''], ['cafe-bank.csv', 'BANK', 'Harbour Pay']]
  for (const [name, source, provider] of files) {
    const response = await fetch(`/samples/${name}`)
    const file = new File([await response.blob()], name)
    const { mapping } = await previewFile(file, source, provider)
    await importFile(file, source, provider, mapping)
  }
}

export default function App() {
  const page = usePage()
  const [session, setSession] = useState<Session>()
  const [overview, setOverview] = useState<Overview>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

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
    const ended = () => { setSession(s => s && { ...s, signedIn: false, email: null, demo: false }); go('log-in') }
    signedOut.addEventListener('signedOut', ended)
    return () => signedOut.removeEventListener('signedOut', ended)
  }, [refresh])

  async function openSample() {
    setBusy(true)
    setError('')
    try {
      await startDemo()
      await addSample()
      await refresh()
      go('')
    } catch (e) {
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
    if (!session.signedIn) return <Landing busy={busy} ai={session.ai} onSample={openSample} />
    if (user && page === 'account') return <AccountPage email={session.email!} onChange={enter} />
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
              <span className="tag">Sample café, made-up data</span>
              <button className="quiet" onClick={() => closeSample('')}>Close sample</button>
              <button className="main" onClick={() => closeSample('sign-up')}>Check my own files</button>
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

function Landing({ busy, ai, onSample }: { busy: boolean; ai: boolean; onSample: () => void }) {
  return (
    <main className="landing">
      <section>
        <h1>Did your card provider pay you everything?</h1>
        <p className="lead">
          PayTrace compares your card sales with your bank statement. It shows every payout that is short, late or missing,
          and writes the message to send your provider.
        </p>
        <div className="actions">
          <button className="main" disabled={busy} onClick={onSample}>{busy ? 'Opening…' : 'Try it with a sample café'}</button>
          <a className="button" href="#sign-up">Check my own files</a>
        </div>
        <p className="note">The sample needs no account. For your own shop, you need a sales report from your card provider and a bank statement, both as CSV files.</p>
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
