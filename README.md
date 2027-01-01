# PayTrace

[![Build](https://github.com/AkshayCu-Codes/paytrace/actions/workflows/build.yml/badge.svg)](https://github.com/AkshayCu-Codes/paytrace/actions/workflows/build.yml)

PayTrace helps small shops and cafés check that their card provider paid them the right amount.

A café takes hundreds of card payments a week. The provider adds them up, takes its fees and refunds, and sends one deposit, sometimes for several days together. If a sale is missed or a refund is taken twice, the owner sees only a deposit that looks about right.

The owner adds two CSV files, a sales report and a bank statement. PayTrace then:

- matches each deposit to the days it paid for
- shows every payout that is short, too large, late or missing
- finds the transactions behind the difference
- writes a message to send to the provider
- answers questions such as "How much did I pay in fees?"

[![The results page: the café looks to be owed €445.79, with five payout problems listed](docs/results.png)](docs/demo.mp4)

[Watch the demo](docs/demo.mp4) (1 min 27 s, captions, no sound). The shop and its data are made up.

## AI that has to prove its answer

Language models make mistakes with money, so code checks what the AI says before the owner sees it.

| The AI's job | The check |
|---|---|
| Read a file layout PayTrace does not know | The owner sees the result before anything is saved. The AI gets column names and masked examples, where `Mary 12.50` becomes `aaaa 99.99`. |
| Find which transactions together explain a wrong payout | Every transaction must exist, and together they must equal the difference to the cent. Otherwise the cause is not shown. |
| Answer questions about the shop's money | Every amount in the answer must match one that PayTrace looked up. Otherwise the answer is not shown. |

Simple problems are solved by plain code, without the AI. If the AI is not available, everything else still works.

The amount check has a limit: it does not prove that a correct amount is used in the right sentence.

## Run it

You need JDK 21 or later, Maven and Node.js. Docker is not needed.

1. Start the app on your own computer. This also starts a temporary PostgreSQL and Kafka, and data is lost when it stops.

   ```bash
   mvn spring-boot:test-run -Dspring-boot.run.main-class=io.github.akshaycu.paytrace.LocalServicesKt
   ```

2. In a second terminal, start the page and open the address it prints.

   ```bash
   cd web && npm install && npm run dev
   ```

3. Choose **Try it with a sample café**, or create an account. The made-up files contain five payout problems, and one of them needs the AI. The files are in [web/public/samples](web/public/samples).

### Demo with a real bakery's sales

The sample can also use real sales from a [French bakery](https://www.kaggle.com/datasets/matthieugimbert/french-bakery-daily-sales), for a period from 1 week to 3 months. Only the sales are real. Which ones were paid by card, the fees, the payouts and the bank lines are simulated, with one to five planted mistakes. PayTrace finds all of them in every period and reports nothing else.

The sales belong to their authors, so they are not in this repository. To build the demo on your own computer, you need Python:

```bash
pip install kagglehub
python -c "import kagglehub; print(kagglehub.dataset_download('matthieugimbert/french-bakery-daily-sales'))"
python demo/build-bakery-demo.py "<the folder it prints>/Bakery sales.csv"
```

Without these files, the page offers the made-up café.

The AI is off by default, because each request is paid. To use it, run these before step 1:

```bash
export PAYTRACE_AI=true
ant auth login   # or set ANTHROPIC_API_KEY, ant CLI: https://platform.claude.com/docs/en/cli-sdks-libraries/cli/quickstart
```

Each shop can use the AI 20 times a day, a sample visitor 5 times, and the whole site 200 times.

Run the tests with `mvn verify`. They use a real PostgreSQL and Kafka. The AI is replaced by scripted replies, so the tests check how its answers are handled, not how good they are. GitHub runs the same tests and builds the web page on [every push](.github/workflows/build.yml).

## Put it online

One Linux server with 4 GB of memory runs everything: the app, PostgreSQL, Kafka, and Caddy, which provides HTTPS.

On a new Ubuntu server, paste [server-setup.sh](server-setup.sh) into the "user data" box when you create it, and allow ports 80 and 443. The site is ready after about ten minutes.

On a server that already has Docker:

```bash
git clone https://github.com/AkshayCu-Codes/paytrace.git && cd paytrace
printf 'SITE_ADDRESS=paytrace.example.com\nDB_PASSWORD=%s\n' "$(openssl rand -hex 24)" > .env
docker compose up -d --build
```

- **Update:** `git pull && docker compose up -d --build`
- **Back up:** `docker compose exec postgres pg_dump -U paytrace paytrace > backup.sql`
- **Switch on the AI:** add `PAYTRACE_AI=true` and `ANTHROPIC_API_KEY` to `.env`, then run `docker compose up -d`

### Monitoring

```bash
docker compose --profile monitoring up -d
```

This also starts two tools that only that computer can open:

- **Grafana** at http://localhost:3000 shows payment events, rejected events, the Kafka queue, web requests and memory on one dashboard.
- **Prometheus** at http://localhost:9090 collects the numbers and checks the alerts.

The Alerts page in Prometheus shows when:

- the app has been down for a minute
- an invalid payment event was rejected in the last 10 minutes
- more than 1000 events have been waiting for five minutes

Alerts are only shown there. They are not sent by email. The [rules](monitoring/alerts.yml) have their own [tests](monitoring/alerts-test.yml).

## How it works

```
CSV files -> column matching -> Kafka (payment-events) -> Java consumer -> PostgreSQL
                                                                              |
React page <- API <- causes and messages <- matching deposits to sales <------+
```

**Stack:** Java 21, Spring Boot, Kafka, PostgreSQL, Flyway, Claude API, React, TypeScript. Tests are in Kotlin.

- **Matching:** a deposit can arrive up to 7 days after the sales and cover up to 4 trading days. Exact matches are made first, so one wrong deposit does not disturb the right ones.
- **Chargebacks:** a disputed sale and its fee are both taken off the payout due. The fee can be larger than the sale.
- **Duplicates:** the same file row always gets the same event ID, and that ID is the primary key. Uploading a file twice, or receiving a Kafka message twice, counts each sale once.
- **Bad data:** unreadable rows are listed with their line number and left out. Invalid Kafka messages go to `payment-events-dlt`.
- **Monitoring:** counts of recorded, skipped and rejected events, request times and Kafka lag are at `/actuator/prometheus` on port 8081, which is not open to visitors.
- **Money:** amounts are whole cents in a `long`, never floating point.

## Load test

Measured on 1 January 2027 on a laptop (Intel i5-11400H, 16 GB, Docker with 4 CPUs). The test ran twice, and the ranges cover both runs.

| What | Result |
|---|---|
| Import 10,000 sales, just after the app starts | 4 to 5 s |
| Import 10,000 sales, after that | 2 to 15 s, usually 3 to 6 s |
| Results page, 1 user | 40 to 54 a second, 95% within 46 ms |
| Results page, 10 users | 70 to 93 a second, 95% within 0.4 s |
| Results page, 50 users | 63 to 102 a second, 95% within 2 s |

- Each shop had a month of made-up sales: 10,000 for the imports and 3,000 for the results page. Users asked again as soon as they had an answer.
- There were no errors. Every row was saved once, the totals were right to the cent, and uploading a file again added nothing.
- **Saving rows in batches made imports faster.** When rows were saved one at a time, the same import took 13 to 25 s. The results page did not change, but its numbers were up to twice as high that day, so treat all of these as rough.
- After 10 seconds the page stops waiting and says that some rows will appear soon.
- The test, the app, the database and other programs shared one laptop, and no network was involved. The numbers show roughly what to expect, not what a real server can do.

To repeat it, start a separate copy, so that your own data is not touched. The test takes two to three minutes, and the last command deletes the copy.

```bash
export DB_PASSWORD=local-test-only
docker compose -p paytrace-load -f compose.yaml -f loadtest/compose.yaml up -d --build --wait app
node loadtest/load-test.mjs
docker compose -p paytrace-load -f compose.yaml -f loadtest/compose.yaml down -v
```

## Accounts and security

- A shop's data belongs to its login. The server takes the shop from the session and never from the address, so one shop cannot ask for another's data.
- Passwords are stored with bcrypt. Repeated wrong guesses are blocked for up to 15 minutes.
- The login cookie cannot be read by scripts, and every change needs a token that other websites cannot send.
- Customer names, card details and other columns in the files are never saved.
- Owners can delete their files or their whole account. Sample shops are deleted after a day.
- Only Caddy can be reached from the internet. The database and Kafka have no open ports.

## Limits

- This is a personal project, and it has not had an outside security review.
- Email addresses are not verified, and a forgotten password cannot be reset, because the app does not send email.
- Everything runs on one server, so the site is down while that server is down. Backups are not automatic.
- Refunds with fees, chargebacks that are paid back after a dispute, and Excel files are not supported.
- Deleted records leave the database at once. Copies in Kafka are cleared automatically, normally within two days.
- Questions, amounts and dates sent to the AI are kept by Anthropic for 30 days.
