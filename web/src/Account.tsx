import { type FormEvent, useState } from 'react'
import { deleteAccount, deleteFiles, logIn, logOut, signUp } from './api'

/** Runs one action at a time and keeps its error. */
function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function run(action: () => Promise<unknown>) {
    setBusy(true)
    setError('')
    try {
      await action()
    } catch (e) {
      setError((e as Error).message)
      setBusy(false)
    }
  }
  return { busy, error, run }
}

export function LogIn({ isNew, onDone }: { isNew: boolean; onDone: () => Promise<void> }) {
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [shown, setShown] = useState(false)
  const { busy, error, run } = useAction()

  function submit(e: FormEvent) {
    e.preventDefault()
    run(async () => {
      await (isNew ? signUp : logIn)(email.trim(), password)
      await onDone()
    })
  }

  return (
    <main className="log-in">
      <form className="card" onSubmit={submit}>
        <h1>{isNew ? 'Create your account' : 'Log in'}</h1>
        <label>
          Email
          <input type="email" name="email" autoComplete="email" required autoFocus maxLength={254} value={email} onChange={e => setEmail(e.target.value)} />
        </label>
        <label>
          Password
          <input type={shown ? 'text' : 'password'} name="password" autoComplete={isNew ? 'new-password' : 'current-password'} required
            minLength={10} maxLength={72} aria-describedby={isNew ? 'password-help' : undefined} value={password} onChange={e => setPassword(e.target.value)} />
        </label>
        <label className="check"><input type="checkbox" checked={shown} onChange={e => setShown(e.target.checked)} /> Show password</label>
        {isNew && <p id="password-help" className="note">Use at least 10 characters. PayTrace cannot reset a forgotten password yet, so save it somewhere safe.</p>}
        {error && <p className="alert" role="alert">{error}</p>}
        <button className="main" disabled={busy}>{busy ? 'One moment…' : isNew ? 'Create account' : 'Log in'}</button>
        {isNew && <p className="note">By creating an account you accept how PayTrace <a href="#privacy">handles your data</a>.</p>}
      </form>
      <p>{isNew ? <>Already have an account? <a href="#log-in">Log in</a></> : <>New here? <a href="#sign-up">Create an account</a></>}</p>
    </main>
  )
}

export function AccountPage({ email, onChange }: { email: string; onChange: () => Promise<void> }) {
  const { busy, error, run } = useAction()
  const [asking, setAsking] = useState<'files' | 'account'>()
  const act = (action: () => Promise<unknown>) => run(async () => { await action(); await onChange() })

  return (
    <main className="account">
      <h1>Your account</h1>
      <p>Logged in as <strong>{email}</strong></p>
      <button disabled={busy} onClick={() => act(logOut)}>Log out</button>
      {error && <p className="alert" role="alert">{error}</p>}
      <section>
        <h2>Delete your files</h2>
        <p>Removes every sale and deposit you added. Your account stays, so you can start again.</p>
        {asking === 'files'
          ? <Confirm busy={busy} label="Yes, delete my files" onYes={() => act(deleteFiles)} onNo={() => setAsking(undefined)} />
          : <button disabled={busy} onClick={() => setAsking('files')}>Delete my files</button>}
      </section>
      <section>
        <h2>Delete your account</h2>
        <p>Removes your login and everything you added, and logs you out on every device.</p>
        {asking === 'account'
          ? <Confirm busy={busy} label="Yes, delete my account" onYes={() => act(deleteAccount)} onNo={() => setAsking(undefined)} />
          : <button className="danger" disabled={busy} onClick={() => setAsking('account')}>Delete my account</button>}
      </section>
    </main>
  )
}

function Confirm({ busy, label, onYes, onNo }: { busy: boolean; label: string; onYes: () => void; onNo: () => void }) {
  return (
    <div className="actions" role="group" aria-label="Confirm">
      <strong>This cannot be undone.</strong>
      <button className="danger" autoFocus disabled={busy} onClick={onYes}>{label}</button>
      <button disabled={busy} onClick={onNo}>Keep it</button>
    </div>
  )
}

export function Privacy() {
  return (
    <main className="text">
      <h1>Privacy</h1>
      <p>PayTrace is a personal project, not a company. Use it to try the idea, and keep your own copy of your records.</p>
      <h2>What is kept</h2>
      <ul>
        <li>Your email address, and your password in a form that cannot be read back.</li>
        <li>From your files: the date, amount, fee, currency, type and transaction ID of each sale and deposit. The files themselves and all other columns are not kept.</li>
        <li>Your internet address and the email used to log in, for a few hours, to stop people guessing passwords.</li>
      </ul>
      <h2>Cookies</h2>
      <p>One keeps you logged in for up to a week, and one protects your account from other websites. There is no tracking or advertising.</p>
      <h2>AI</h2>
      <p>
        The AI features use Claude, made by Anthropic, and only when they are switched on. For a file with unfamiliar columns, Claude gets the
        column names and examples with every letter and number replaced. When you ask a question or search for a cause, it gets your
        question and the dates, amounts and fees it needs, but not the transaction IDs from your files. Anthropic keeps these requests for 30 days.
      </p>
      <h2>Deleting your data</h2>
      <p>
        You can delete your files or your whole account at any time from the Account page. The records go at once. Copies waiting in the
        message queue are cleared automatically, normally within two days. The sample café is deleted when you close it, or after a day.
      </p>
      <h2>Questions</h2>
      <p>Ask on the <a href="https://github.com/AkshayCu-Codes/paytrace/issues">project page</a>. It is public, so do not post any payment details there.</p>
    </main>
  )
}
