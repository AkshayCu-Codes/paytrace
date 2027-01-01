import { useEffect, useState } from 'react'
import { importFile, longDate, money, previewFile, type Imported, type Mapping, type Preview, type Source } from './api'

type Field = { key: Exclude<keyof Mapping, 'dateOrder'>; label: string; needed?: boolean }

const steps: Record<Source, { title: string; help: string; fields: Field[] }> = {
  SALES: {
    title: 'Your card sales',
    help: 'Download a transaction or sales report as CSV from your card provider’s website. It should list every sale and its fee.',
    fields: [
      { key: 'date', label: 'Date', needed: true }, { key: 'amount', label: 'Amount before fees', needed: true }, { key: 'fee', label: 'Fee' },
      { key: 'type', label: 'Sale, refund or chargeback' }, { key: 'status', label: 'Successful or failed' }, { key: 'reference', label: 'Transaction ID' },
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

export default function Import({ onDone }: { onDone: () => void }) {
  const [source, setSource] = useState<Source>('SALES')
  const [done, setDone] = useState<Partial<Record<Source, Imported>>>({})
  const [saving, setSaving] = useState(false)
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
      <Step key={source + (done[source] ? 'again' : '')} source={source} onSaving={setSaving} onImported={finished} />
      {(done.SALES || done.BANK) && <button className={done.BANK ? 'main' : ''} disabled={saving} onClick={onDone}>See my results</button>}
    </main>
  )
}

function Summary({ source, result: r }: { source: Source; result: Imported }) {
  const what = source === 'SALES' ? 'transactions' : 'deposits'
  return (
    <p className="checked">
      Added {r.added} {what}.{r.alreadyThere > 0 && ` ${r.alreadyThere} were already here, so they were not counted twice.`}
      {r.problemCount > 0 && ` ${r.problemCount} rows could not be read and were left out.`}
      {!r.finished && ' Some are still being saved and will appear soon.'}
    </p>
  )
}

function Step({ source, onSaving, onImported }: { source: Source; onSaving: (saving: boolean) => void; onImported: (r: Imported) => void }) {
  const step = steps[source]
  const [file, setFile] = useState<File>()
  const [preview, setPreview] = useState<Preview>()
  const [provider, setProvider] = useState('')
  const [checked, setChecked] = useState('') // the provider name that the preview was made with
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
      const found = await previewFile(chosen, source, provider)
      setPreview(found)
      setProvider(found.provider)
      setChecked(found.provider)
    })
  }

  // Results opened before every row is saved would show a wrong total.
  const save = async () => {
    onSaving(true)
    try {
      onImported(await importFile(file!, source, provider, preview!.mapping))
    } finally {
      onSaving(false)
    }
  }

  const change = (mapping: Mapping) => run(async () => {
    const next = await previewFile(file!, source, provider, mapping)
    setPreview({ ...next, foundBy: preview!.foundBy })
    setChecked(provider)
  })

  const m = preview?.mapping
  const ready = !!m && step.fields.every(f => !f.needed || m[f.key]) && (source === 'SALES' || !!provider.trim())
  const current = ready && provider === checked

  // Looks for the provider's deposits shortly after the last key press.
  useEffect(() => {
    if (!file || !preview || !ready || busy || provider === checked) return
    let outdated = false
    const timer = setTimeout(async () => {
      try {
        const next = await previewFile(file, source, provider, preview.mapping)
        if (outdated) return
        setPreview({ ...next, foundBy: preview.foundBy })
        setChecked(provider)
        setError('')
      } catch (e) {
        if (!outdated) setError((e as Error).message)
      }
    }, 400)
    return () => {
      outdated = true
      clearTimeout(timer)
    }
  }, [file, source, preview, provider, checked, ready, busy])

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
            {source === 'BANK' && (
              <label className="wide">
                <b>Card provider’s name</b>
                <input value={provider} placeholder="For example, SumUp" autoComplete="off" aria-invalid={!provider.trim()} onChange={e => setProvider(e.target.value)} />
                <small>As your bank statement writes it. Deposits are found as you type.</small>
              </label>
            )}
            {step.fields.map(f => (
              <label key={f.key}>
                <span><b>{f.label}</b>{!f.needed && ' (optional)'}</span>
                <select value={m[f.key] ?? ''} disabled={busy} aria-invalid={!!f.needed && !m[f.key]} onChange={e => change({ ...m, [f.key]: e.target.value || null })}>
                  <option value="">{f.needed ? 'Choose a column' : 'Not in this file'}</option>
                  {preview.columns.map(c => <option key={c}>{c}</option>)}
                </select>
              </label>
            ))}
            <label>
              <b>Dates are written</b>
              <select value={m.dateOrder} disabled={busy} onChange={e => change({ ...m, dateOrder: e.target.value as Mapping['dateOrder'] })}>
                <option value="DAY_FIRST">Day first, as in Ireland</option>
                <option value="MONTH_FIRST">Month first, as in the US</option>
              </select>
            </label>
          </div>
          {ready && preview.examples.length > 0 && (
            <table>
              <caption>First rows, as PayTrace reads them</caption>
              <thead><tr><th>Date</th><th>Kind</th><th>Amount</th>{source === 'SALES' && <th>Fee</th>}</tr></thead>
              <tbody>
                {preview.examples.map((e, i) => (
                  <tr key={i}>
                    <td>{longDate(e.date)}</td><td>{{ PAYMENT: 'Sale', REFUND: 'Refund', CHARGEBACK: 'Chargeback', PAYOUT: 'Deposit' }[e.type]}</td>
                    <td>{money(e.amountCents, e.currency)}</td>{source === 'SALES' && <td>{money(e.feeCents, e.currency)}</td>}
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {current && !busy && preview.ready === 0 && <p className="alert">No {source === 'SALES' ? 'sales' : 'deposits from this provider'} were found. Check the choices above.</p>}
          {preview.problemCount > 0 && (
            <details>
              <summary>{preview.problemCount} rows cannot be read and will be left out</summary>
              <ul>{preview.problems.map(p => <li key={p.line}>Line {p.line}: {p.reason}</li>)}</ul>
            </details>
          )}
          <button className="main" disabled={busy || !current || !preview.ready}
            onClick={() => run(save)}>
            {busy ? 'Working…' : !ready ? 'Fill in the marked fields' : !current ? 'Looking for deposits…'
              : `Add ${preview.ready} ${source === 'SALES' ? 'transactions' : 'deposits'}`}
          </button>
        </>
      )}
    </section>
  )
}
