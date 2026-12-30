import { useState } from 'react'
import { importFile, longDate, money, previewFile, type Imported, type Mapping, type Preview, type Source } from './api'

type Field = { key: Exclude<keyof Mapping, 'dateOrder'>; label: string; needed?: boolean }

const steps: Record<Source, { title: string; help: string; fields: Field[] }> = {
  SALES: {
    title: 'Your card sales',
    help: 'Download a transaction or sales report as CSV from your card provider’s website. It should list every sale and its fee.',
    fields: [
      { key: 'date', label: 'Date', needed: true }, { key: 'amount', label: 'Amount before fees', needed: true }, { key: 'fee', label: 'Fee' },
      { key: 'type', label: 'Sale or refund' }, { key: 'status', label: 'Successful or failed' }, { key: 'reference', label: 'Transaction ID' },
      { key: 'currency', label: 'Currency' },
    ],
  },
  BANK: {
    title: 'Your bank statement',
    help: 'Download a CSV statement from your bank for the same dates, plus one more week. Only deposits from your card provider are saved.',
    fields: [
      { key: 'date', label: 'Date', needed: true }, { key: 'description', label: 'Description', needed: true }, { key: 'amount', label: 'Money in', needed: true },
      { key: 'currency', label: 'Currency' },
    ],
  },
}

export default function Import({ shop, onDone }: { shop: string; onDone: () => void }) {
  const [source, setSource] = useState<Source>('SALES')
  const [done, setDone] = useState<Partial<Record<Source, Imported>>>({})
  const finished = (result: Imported) => {
    setDone(d => ({ ...d, [source]: result }))
    if (source === 'SALES') setSource('BANK')
  }
  return (
    <main className="import">
      <h1>Add your files</h1>
      <div className="tabs" role="group" aria-label="File to add">
        <button aria-pressed={source === 'SALES'} onClick={() => setSource('SALES')}>1. Card sales{done.SALES && ' ✓'}</button>
        <button aria-pressed={source === 'BANK'} onClick={() => setSource('BANK')}>2. Bank statement{done.BANK && ' ✓'}</button>
      </div>
      <div aria-live="polite">{Object.entries(done).map(([key, result]) => <Summary key={key} source={key as Source} result={result} />)}</div>
      <Step key={source + (done[source] ? 'again' : '')} shop={shop} source={source} onImported={finished} />
      {(done.SALES || done.BANK) && <button className={done.BANK ? 'main' : ''} onClick={onDone}>See my results</button>}
    </main>
  )
}

function Summary({ source, result: r }: { source: Source; result: Imported }) {
  const what = source === 'SALES' ? 'sales and refunds' : 'deposits'
  return (
    <p className="checked">
      Added {r.added} {what}.{r.alreadyThere > 0 && ` ${r.alreadyThere} were already here, so they were not counted twice.`}
      {r.problemCount > 0 && ` ${r.problemCount} rows could not be read and were left out.`}
      {!r.finished && ' Some are still being saved and will appear soon.'}
    </p>
  )
}

function Step({ shop, source, onImported }: { shop: string; source: Source; onImported: (r: Imported) => void }) {
  const step = steps[source]
  const [file, setFile] = useState<File>()
  const [preview, setPreview] = useState<Preview>()
  const [provider, setProvider] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function run(action: () => Promise<void>) {
    setBusy(true)
    setError('')
    try {
      await action()
    } catch (e) {
      setError((e as Error).message)
    } finally {
      setBusy(false)
    }
  }

  const choose = (chosen?: File) => {
    if (!chosen) return
    setFile(chosen)
    setPreview(undefined)
    run(async () => {
      if (chosen.size > 5 * 1024 * 1024) throw new Error('This file is larger than 5 MB. Split it by month.')
      const found = await previewFile(shop, chosen, source, provider)
      setPreview(found)
      setProvider(found.provider)
    })
  }

  const change = (mapping: Mapping, payer = provider) => run(async () => {
    const next = await previewFile(shop, file!, source, payer, mapping)
    setPreview({ ...next, foundBy: preview!.foundBy })
  })

  const m = preview?.mapping
  const ready = !!m && step.fields.every(f => !f.needed || m[f.key]) && (source === 'SALES' || !!provider.trim())

  return (
    <section className="step">
      <h2>{step.title}</h2>
      <p>{step.help}</p>
      <label className="drop" onDragOver={e => e.preventDefault()} onDrop={e => { e.preventDefault(); choose(e.dataTransfer.files[0]) }}>
        <input type="file" accept=".csv,text/csv" onChange={e => { choose(e.target.files?.[0]); e.target.value = '' }} />
        <span>{file ? file.name : 'Choose a CSV file, or drop it here'}</span>
      </label>
      {busy && !preview && <p>Reading the file…</p>}
      {error && <p className="alert" role="alert">{error}</p>}
      {preview && m && (
        <>
          <p>
            {preview.foundBy === 'AI' ? 'AI matched these columns from their names. Check that they are right.'
              : preview.foundBy === 'RULES' ? 'These columns were recognised. Change any that are wrong.'
              : 'These columns are not familiar. Choose what each one holds.'}
          </p>
          <div className="fields">
            {step.fields.map(f => (
              <label key={f.key}>
                {f.label}{!f.needed && ' (optional)'}
                <select value={m[f.key] ?? ''} disabled={busy} onChange={e => change({ ...m, [f.key]: e.target.value || null })}>
                  <option value="">{f.needed ? 'Choose a column' : 'Not in this file'}</option>
                  {preview.columns.map(c => <option key={c}>{c}</option>)}
                </select>
              </label>
            ))}
            <label>
              Dates are written
              <select value={m.dateOrder} disabled={busy} onChange={e => change({ ...m, dateOrder: e.target.value as Mapping['dateOrder'] })}>
                <option value="DAY_FIRST">Day first, as in Ireland</option>
                <option value="MONTH_FIRST">Month first, as in the US</option>
              </select>
            </label>
            {source === 'BANK' && (
              <label>
                Card provider’s name in the statement
                <input value={provider} placeholder="For example, SumUp" onChange={e => setProvider(e.target.value)} onBlur={() => ready && change(m)} />
              </label>
            )}
          </div>
          {preview.examples.length > 0 && (
            <table>
              <caption>First rows, as PayTrace reads them</caption>
              <thead><tr><th>Date</th><th>Kind</th><th>Amount</th>{source === 'SALES' && <th>Fee</th>}</tr></thead>
              <tbody>
                {preview.examples.map((e, i) => (
                  <tr key={i}>
                    <td>{longDate(e.date)}</td><td>{{ PAYMENT: 'Sale', REFUND: 'Refund', PAYOUT: 'Deposit' }[e.type]}</td>
                    <td>{money(e.amountCents, e.currency)}</td>{source === 'SALES' && <td>{money(e.feeCents, e.currency)}</td>}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {ready && !busy && preview.ready === 0 && <p className="alert">No {source === 'SALES' ? 'sales' : 'deposits from this provider'} were found. Check the choices above.</p>}
          {preview.problemCount > 0 && (
            <details>
              <summary>{preview.problemCount} rows cannot be read and will be left out</summary>
              <ul>{preview.problems.map(p => <li key={p.line}>Line {p.line}: {p.reason}</li>)}</ul>
            </details>
          )}
          <button className="main" disabled={busy || !ready || !preview.ready}
            onClick={() => run(async () => onImported(await importFile(shop, file!, source, provider, m)))}>
            {busy ? 'Working…' : `Add ${preview.ready} ${source === 'SALES' ? 'sales and refunds' : 'deposits'}`}
          </button>
        </>
      )}
    </section>
  )
}
