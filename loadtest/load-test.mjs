// Measures file imports and the results page with made-up shops. Takes two to three minutes and needs only Node.js.
// Usage: node loadtest/load-test.mjs [address]
const site = process.argv[2] ?? 'http://localhost:18080'
const IMPORTS = 3
const IMPORT_ROWS = 10_000
const PAGE_ROWS = 3_000
const PAGE_SHOPS = 3
const USERS = [1, 10, 50]
const SECONDS = 10
const DAYS = 30

const visitors = []
const check = (ok, message) => { if (!ok) throw new Error(message) }
const euros = cents => (cents / 100).toFixed(2)
const day = n => new Date(Date.UTC(2026, 10, 1 + n)).toISOString().slice(0, 10)

/** A month of sales, and a bank statement in which every deposit is right. */
function shopFiles(rows) {
  const due = Array(DAYS).fill(0)
  let salesCents = 0
  let sales = 'Transaction ID,Date,Type,Status,Amount,Fee,Currency\n'
  for (let i = 0; i < rows; i++) {
    const amount = 300 + (i * 7919) % 5000
    const fee = Math.round(amount * 0.017)
    due[i % DAYS] += amount - fee
    salesCents += amount
    sales += `T-${i},${day(i % DAYS)},PAYMENT,SUCCESSFUL,${euros(amount)},${euros(fee)},EUR\n`
  }
  const bank = 'Date,Details,Credit\n' + due.map((cents, i) => `${day(i + 1)},SUMUP PAYOUT ${i},${euros(cents)}\n`).join('')
  return { sales, bank, salesCents, dueCents: due.reduce((a, b) => a + b) }
}

/** One signed-in visitor, with the cookies a browser would keep. */
class Visitor {
  cookies = new Map()

  async call(path, init = {}) {
    const headers = {
      ...init.headers,
      Cookie: [...this.cookies].map(([k, v]) => `${k}=${v}`).join('; '),
      'X-XSRF-TOKEN': this.cookies.get('XSRF-TOKEN') ?? '',
    }
    const response = await fetch(`${site}/api${path}`, { ...init, headers })
    for (const cookie of response.headers.getSetCookie()) {
      const [, name, value] = cookie.match(/^([^=]+)=([^;]*)/)
      this.cookies.set(name, value)
    }
    const text = await response.text()
    check(response.ok, `${path} answered ${response.status}: ${text.slice(0, 200)}`)
    return text ? JSON.parse(text) : undefined
  }

  async signIn() {
    await this.call('/session')
    await this.call('/account/demo', { method: 'POST' })
    await this.call('/session')
  }

  async upload(csv, source, cents) {
    const form = mapping => {
      const body = new FormData()
      body.append('file', new Blob([csv], { type: 'text/csv' }), 'file.csv')
      body.append('source', source)
      body.append('provider', source === 'BANK' ? 'SumUp' : '')
      if (mapping) body.append('mapping', new Blob([JSON.stringify(mapping)], { type: 'application/json' }))
      return { method: 'POST', body }
    }
    const { mapping } = await this.call('/shop/imports/preview', form())
    const start = performance.now()
    const result = await this.call('/shop/imports', form(mapping))
    check(result.problemCount === 0, `Some rows could not be read: ${JSON.stringify(result)}`)
    // The app answers after 10 seconds even if rows are still on their way, so wait here for the last one.
    while (!result.finished && await this.recorded(source) < cents) {
      check(performance.now() - start < 60_000, 'Rows are missing after a minute')
      await new Promise(resolve => setTimeout(resolve, 200))
    }
    return { ...result, seconds: (performance.now() - start) / 1000 }
  }

  /** The cents recorded so far. */
  async recorded(source) {
    const report = await this.call(`/shop/report?from=${day(0)}&to=${day(DAYS)}`)
    return report.reduce((sum, d) => sum + (source === 'SALES' ? d.paymentsCents : d.paidOutCents), 0)
  }
}

async function newShop(rows) {
  const files = shopFiles(rows)
  const visitor = new Visitor()
  await visitor.signIn()
  visitors.push(visitor)
  const sales = await visitor.upload(files.sales, 'SALES', files.salesCents)
  check(sales.added === rows, `Added ${sales.added} of ${rows} rows`)
  await visitor.upload(files.bank, 'BANK', files.dueCents)
  const { totals: [total], settlements } = await visitor.call('/shop/overview')
  check(total.dueCents === files.dueCents && total.receivedCents === files.dueCents, 'The totals are wrong')
  check(settlements.length === DAYS && settlements.every(s => s.status === 'MATCHED'), 'A right deposit was not matched')
  return { visitor, files, seconds: sales.seconds, finished: sales.finished }
}

/** Every user asks again as soon as the last answer arrives. */
async function readPages(shops, users, seconds) {
  const times = []
  let errors = 0
  const start = performance.now()
  const end = start + seconds * 1000
  await Promise.all(Array.from({ length: users }, async (_, i) => {
    const shop = shops[i % shops.length]
    while (performance.now() < end) {
      const sent = performance.now()
      try {
        const { totals } = await shop.visitor.call('/shop/overview')
        check(totals[0].dueCents === shop.files.dueCents, 'Wrong total')
        times.push(performance.now() - sent)
      } catch {
        errors++
      }
    }
  }))
  const elapsed = (performance.now() - start) / 1000
  times.sort((a, b) => a - b)
  const at = share => times.length ? Math.round(times[Math.ceil(times.length * share) - 1]) : NaN
  return { users, perSecond: Math.round(times.length / elapsed), 'median ms': at(0.5), 'p95 ms': at(0.95), 'slowest ms': at(1), errors }
}

try {
  // The first import also warms up the app, so it is shown on its own.
  const first = await newShop(IMPORT_ROWS)
  console.log(`First import of ${IMPORT_ROWS} sales: ${first.seconds.toFixed(1)} s`)

  const imports = []
  let slow = 0
  for (let i = 0; i < IMPORTS; i++) {
    const shop = await newShop(IMPORT_ROWS)
    imports.push(shop.seconds)
    if (!shop.finished) slow++
    if (i === 0) {
      const again = await shop.visitor.upload(shop.files.sales, 'SALES', shop.files.salesCents)
      check(again.added === 0 && again.alreadyThere === IMPORT_ROWS, 'A second upload added rows')
    }
  }
  imports.sort((a, b) => a - b)
  const median = imports[Math.floor(IMPORTS / 2)]
  console.log(`Next ${IMPORTS} imports: median ${median.toFixed(1)} s, ` +
    `${imports[0].toFixed(1)} to ${imports.at(-1).toFixed(1)} s, about ${Math.round(IMPORT_ROWS / median)} rows a second, ${slow} took longer than the app waits`)
  console.log('Every row arrived once, every total was right, and a second upload added nothing.\n')

  const shops = []
  for (let i = 0; i < PAGE_SHOPS; i++) shops.push(await newShop(PAGE_ROWS))
  await readPages(shops, 10, 5) // warm-up
  const results = []
  for (const users of USERS) results.push(await readPages(shops, users, SECONDS))
  console.log(`Results page for shops with ${PAGE_ROWS} sales, ${SECONDS} s for each row:`)
  console.table(results)
  if (results.some(r => r.errors)) process.exitCode = 1
} finally {
  for (const visitor of visitors) await visitor.call('/account', { method: 'DELETE' }).catch(() => {})
}
