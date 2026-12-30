import { useCallback, useEffect, useState } from 'react'
import { deleteEverything, importFile, loadOverview, previewFile, type Overview, type Source } from './api'
import Dashboard from './Dashboard'
import Import from './Import'
import { Receipt, sampleReceipt } from './Receipt'

type Shop = { id: string; sample: boolean }

const KEY = 'paytrace-shop'

function savedShop(): Shop | null {
  try {
    return JSON.parse(localStorage.getItem(KEY) ?? 'null')
  } catch {
    return null
  }
}

function newShop(sample: boolean): Shop {
  const shop = { id: `${sample ? 'sample' : 'shop'}-${crypto.randomUUID()}`, sample }
  localStorage.setItem(KEY, JSON.stringify(shop))
  return shop
}

/** The sample goes through the same import as a real shop's files. */
async function addSample(shop: string) {
  const files: [string, Source, string][] = [['cafe-sales.csv', 'SALES', ''], ['cafe-bank.csv', 'BANK', 'Harbour Pay']]
  for (const [name, source, provider] of files) {
    const response = await fetch(`/samples/${name}`)
    const file = new File([await response.blob()], name)
    const { mapping } = await previewFile(shop, file, source, provider)
    await importFile(shop, file, source, provider, mapping)
  }
}

export default function App() {
  const [shop, setShop] = useState(savedShop)
  const [overview, setOverview] = useState<Overview>()
  const [adding, setAdding] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  const refresh = useCallback(async (id: string) => {
    setError('')
    try {
      setOverview(await loadOverview(id))
    } catch (e) {
      setError((e as Error).message)
    }
  }, [])

  useEffect(() => {
    if (shop && !busy) refresh(shop.id)
  }, [shop, busy, refresh])

  async function openSample() {
    setBusy(true)
    setError('')
    const sample = newShop(true)
    try {
      await addSample(sample.id)
      setShop(sample)
    } catch (e) {
      localStorage.removeItem(KEY)
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  async function leave() {
    if (!shop) return
    if (!shop.sample && !confirm('Delete everything you uploaded? This cannot be undone.')) return
    try {
      await deleteEverything(shop.id)
      localStorage.removeItem(KEY)
      setShop(null)
      setOverview(undefined)
      setAdding(false)
    } catch (e) {
      setError((e as Error).message)
    }
  }

  const empty = overview && !overview.settlements.length && !overview.unexplainedDeposits.length

  return (
    <>
      <header className="bar">
        <span className="logo">PayTrace</span>
        {shop && (
          <nav>
            {shop.sample && <span className="tag">Sample café, made-up data</span>}
            {!shop.sample && !adding && !empty && <button className="quiet" onClick={() => setAdding(true)}>Add files</button>}
            <button className="quiet" onClick={leave}>{shop.sample ? 'Close sample' : 'Delete my data'}</button>
          </nav>
        )}
      </header>
      {error && <p className="alert" role="alert">{error} {shop && <button className="link" onClick={() => refresh(shop.id)}>Try again</button>}</p>}
      {!shop && <Landing busy={busy} onSample={openSample} onOwn={() => setShop(newShop(false))} />}
      {shop && !overview && !error && <main><p>Loading…</p></main>}
      {shop && overview && (empty || adding
        ? <Import shop={shop.id} onDone={() => { setAdding(false); refresh(shop.id) }} />
        : <Dashboard shop={shop.id} overview={overview} />)}
    </>
  )
}

function Landing({ busy, onSample, onOwn }: { busy: boolean; onSample: () => void; onOwn: () => void }) {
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
          <button disabled={busy} onClick={onOwn}>Check my own files</button>
        </div>
        <p className="note">You need two CSV files: a sales report from your card provider and a statement from your bank.</p>
      </section>
      <Receipt payout={sampleReceipt} />
      <section className="points">
        <div>
          <h2>Reads any provider’s file</h2>
          <p>Familiar columns are matched straight away. AI reads the rest from the column names, and never sees your customers’ details.</p>
        </div>
        <div>
          <h2>Finds the reason</h2>
          <p>A missed sale, a refund taken twice, a payout that never came. When several sales are mixed up, AI searches for the combination.</p>
        </div>
        <div>
          <h2>Checks its own work</h2>
          <p>AI can be wrong about money. PayTrace only shows a cause if the figures add up to the cent.</p>
        </div>
      </section>
    </main>
  )
}
