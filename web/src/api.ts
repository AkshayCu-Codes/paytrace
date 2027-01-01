export type Status = 'MATCHED' | 'SHORT' | 'OVER' | 'MISSING' | 'PENDING'
export type Source = 'SALES' | 'BANK'

export type Entry = { eventId: string; type: 'PAYMENT' | 'REFUND' | 'CHARGEBACK' | 'PAYOUT'; amountCents: number; feeCents: number; businessDate: string; reference: string | null }

export type Payout = {
  from: string
  to: string
  currency: string
  paymentsCents: number
  refundsCents: number
  chargebacksCents: number
  feesCents: number
  dueCents: number
  receivedCents: number
  differenceCents: number
  status: Status
  depositDates: string[]
  result: { status: 'BALANCED' | 'CONFIRMED' | 'NEEDS_REVIEW' | 'NOT_DUE_YET'; cause: string | null; explanation: string; evidence: Entry[] }
  message: string | null
}

export type Totals = { currency: string; dueCents: number; receivedCents: number; feesCents: number; shortCents: number; overCents: number; pendingCents: number }
export type Overview = { totals: Totals[]; settlements: Payout[]; unexplainedDeposits: Entry[] }

export type Mapping = {
  date: string | null
  amount: string | null
  fee: string | null
  type: string | null
  status: string | null
  reference: string | null
  currency: string | null
  description: string | null
  dateOrder: 'DAY_FIRST' | 'MONTH_FIRST'
}
export type Problem = { line: number; reason: string }
export type Preview = {
  columns: string[]
  mapping: Mapping
  foundBy: 'RULES' | 'AI' | 'NOBODY'
  provider: string
  examples: { date: string; type: string; amountCents: number; feeCents: number; currency: string }[]
  ready: number
  ignored: number
  problemCount: number
  problems: Problem[]
}
export type Imported = { added: number; alreadyThere: number; ignored: number; problemCount: number; problems: Problem[]; finished: boolean }

export type Session = { signedIn: boolean; email: string | null; demo: boolean; ai: boolean }

/** Tells the page that the login has ended, for example after a week. */
export const signedOut = new EventTarget()

const csrfToken = () => decodeURIComponent(document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]*)/)?.[1] ?? '')

async function call<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/api${path}`, { ...init, headers: { ...init?.headers, 'X-XSRF-TOKEN': csrfToken() } })
  } catch {
    throw new Error('PayTrace cannot be reached. Check your connection and try again.')
  }
  if (!response.ok) {
    if (response.status === 401) {
      signedOut.dispatchEvent(new Event('signedOut'))
      throw new Error('You have been logged out. Log in to carry on.')
    }
    if (response.status === 403) throw new Error('This page has been open for a while. Reload it and try again.')
    if (response.status === 413) throw new Error('This file is larger than 5 MB. Split it by month.')
    const problem = await response.json().catch(() => null)
    // A proxy answers for a server that is not running, without a "detail".
    throw new Error(problem?.detail ?? 'PayTrace is not responding. Try again in a moment.')
  }
  const text = await response.text()
  return (text ? JSON.parse(text) : undefined) as T
}

const json = (body: unknown): RequestInit => ({ method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })

export const loadSession = () => call<Session>('/session')
export const signUp = (email: string, password: string) => call<void>('/account', json({ email, password }))
export const logIn = (email: string, password: string) => call<void>('/session', json({ email, password }))
export const startDemo = () => call<void>('/account/demo', { method: 'POST' })
export const logOut = () => call<void>('/session', { method: 'DELETE' })
export const deleteAccount = () => call<void>('/account', { method: 'DELETE' })

function form(file: File, source: Source, provider: string, mapping?: Mapping) {
  const body = new FormData()
  body.append('file', file)
  body.append('source', source)
  body.append('provider', provider)
  if (mapping) body.append('mapping', new Blob([JSON.stringify(mapping)], { type: 'application/json' }))
  return { method: 'POST', body }
}

export const loadOverview = () => call<Overview>('/shop/overview')
export const previewFile = (file: File, source: Source, provider: string, mapping?: Mapping) =>
  call<Preview>('/shop/imports/preview', form(file, source, provider, mapping))
export const importFile = (file: File, source: Source, provider: string, mapping: Mapping) =>
  call<Imported>('/shop/imports', form(file, source, provider, mapping))
export const investigate = (p: Payout) =>
  call<Payout>(`/shop/investigations?${new URLSearchParams({ date: p.to, currency: p.currency })}`, { method: 'POST' })
export const ask = (question: string) => call<{ checked: boolean; text: string }>('/shop/questions', json({ question }))
export const deleteFiles = () => call<void>('/shop', { method: 'DELETE' })

export const money = (cents: number, currency: string) =>
  new Intl.NumberFormat('en-IE', { style: 'currency', currency, currencyDisplay: 'narrowSymbol' }).format(cents / 100)

const at = (date: string) => new Date(`${date}T12:00:00`)
export const longDate = (date: string) => at(date).toLocaleDateString('en-IE', { weekday: 'short', day: 'numeric', month: 'short' })

export function period(from: string, to: string) {
  if (from === to) return longDate(to)
  const first = at(from).toLocaleDateString('en-IE', from.slice(0, 7) === to.slice(0, 7) ? { day: 'numeric' } : { day: 'numeric', month: 'short' })
  return `${first} to ${at(to).toLocaleDateString('en-IE', { day: 'numeric', month: 'short' })}`
}
