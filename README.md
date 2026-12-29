# PayTrace

Payment, fee and payout reporting for merchants. It shows what each merchant should have been paid each day, what they were actually paid, and any difference. When a payout is wrong, an AI agent investigates the cause.

```
POST /api/events -> Kafka (payment-events) -> Java consumer -> PostgreSQL -> daily report API -> React page
                                                  \-> payment-events-dlt (messages that cannot be processed)
```

## The payout investigator

`POST /api/merchants/{id}/investigations?date=2026-12-01&currency=EUR`

1. Java calculates the difference. If the day balances, the model is not called.
2. Claude looks through the ledger with two read-only tools, then proposes a cause and cites the entries behind it.
3. Java checks that every cited entry exists and that the cause explains the difference to the cent. If so, the result is `CONFIRMED`. Otherwise it is `NEEDS_REVIEW`, and the model's explanation is not shown.

The model never does the final arithmetic and never changes data. The tools take no merchant ID, so it cannot ask for another merchant's records. It gets at most six requests per investigation.

The check covers the cause and the figures. It does not check the wording of the explanation.

**Stack:** Java 21, Spring Boot, Kafka, PostgreSQL, Flyway, Claude API, React, TypeScript. Tests are in Kotlin.

## Run it

You need JDK 21 or later, Maven and Node.js. Docker is not needed.

1. Start the app:

   ```bash
   mvn spring-boot:test-run -Dspring-boot.run.main-class=io.github.akshaycu.paytrace.LocalServicesKt
   ```

   This starts a temporary PostgreSQL and Kafka, then the app on port 8080, and sends example events for the merchant `cafe-1`. Data is lost when it stops. In IntelliJ, you can run `main` in `LocalServices.kt` instead.
2. In a second terminal, start the page with `cd web && npm install && npm run dev`, and open the address it prints. Choose **Show report**. 1 December balances, 2 December is overpaid by €25.00 and 3 December is underpaid by €48.75.
3. To send your own event:

   ```bash
   curl -X POST localhost:8080/api/events -H 'Content-Type: application/json' -d '{"eventId":"5f0c6a52-6c1e-4c57-9f5e-0b7f3a1d2c44","merchantId":"cafe-2","type":"PAYMENT","amountCents":10000,"feeCents":250,"currency":"EUR","businessDate":"2026-12-01"}'
   ```

4. To use the investigator, set up Claude credentials before starting the app: `ant auth login   # or set ANTHROPIC_API_KEY, ant CLI: https://platform.claude.com/docs/en/cli-sdks-libraries/cli/quickstart`. Each investigation is a paid API call. Everything else works without this.

To run the tests, use `mvn verify`. They use a real PostgreSQL and a real Kafka broker. Claude is replaced by scripted replies, so the tests are free, but they do not measure how good its answers are.

## Design choices

- **Duplicates:** Kafka can deliver a message more than once. The event ID is the primary key and inserts use `ON CONFLICT DO NOTHING`, so each event counts once.
- **Ordering:** messages are keyed by merchant, so one merchant's events stay in order.
- **Bad messages:** invalid messages go straight to a dead-letter topic. Other failures are retried three times first.
- **Money:** amounts are whole cents in a `long`, never floating point.
- **Report:** one SQL query groups by day and currency. Payout due = payments - refunds - fees.
- **Monitoring:** `/actuator/prometheus` counts recorded and duplicate events.

## Limits

There is no login, so it is not ready for real data, and anyone who can reach it could run paid investigations. Claude Opus 5.6 requests are kept for 30 days by Anthropic. An event that reuses an ID with different details is treated as a duplicate and ignored.

Built with help from Claude Code.
