# PayTrace

PayTrace helps small shops and cafés check that their card provider paid them the right amount.

A café takes hundreds of card payments a week. The provider adds them up, takes its fees and refunds, and sends one deposit, sometimes for several days together. If a sale is missed or a refund is taken twice, the owner sees only a deposit that looks about right.

The owner adds two CSV files, a sales report and a bank statement. PayTrace then:

- matches each deposit to the days it paid for
- shows every payout that is short, too large, late or missing
- finds the transactions behind the difference
- writes a message to send to the provider
- answers questions such as "How much did I pay in fees?"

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

1. Start the app. This also starts a temporary PostgreSQL and Kafka, and data is lost when it stops.

   ```bash
   mvn spring-boot:test-run -Dspring-boot.run.main-class=io.github.akshaycu.paytrace.LocalServicesKt
   ```

2. In a second terminal, start the page and open the address it prints.

   ```bash
   cd web && npm install && npm run dev
   ```

3. Choose **Try it with a sample café**. The made-up files contain five payout problems, and one of them needs the AI. The files are in [web/public/samples](web/public/samples).

To use the AI, set up Claude API credentials before step 1. Each request is paid.

```bash
ant auth login   # or set ANTHROPIC_API_KEY, ant CLI: https://platform.claude.com/docs/en/cli-sdks-libraries/cli/quickstart
```

Run the tests with `mvn verify`. They use a real PostgreSQL and Kafka. The AI is replaced by scripted replies, so the tests check how its answers are handled, not how good they are.

## How it works

```
CSV files -> column matching -> Kafka (payment-events) -> Java consumer -> PostgreSQL
                                                                              |
React page <- API <- causes and messages <- matching deposits to sales <------+
```

**Stack:** Java 21, Spring Boot, Kafka, PostgreSQL, Flyway, Claude API, React, TypeScript. Tests are in Kotlin.

- **Matching:** a deposit can arrive up to 7 days after the sales and cover up to 4 trading days. Exact matches are made first, so one wrong deposit does not disturb the right ones.
- **Duplicates:** the same file row always gets the same event ID, and that ID is the primary key. Uploading a file twice, or receiving a Kafka message twice, counts each sale once.
- **Bad data:** unreadable rows are listed with their line number and left out. Invalid Kafka messages go to `payment-events-dlt`.
- **Money:** amounts are whole cents in a `long`, never floating point.
- **Other systems** can send single events to `POST /api/events` and read daily totals from `GET /api/merchants/{id}/report`.

## Limits

- **Not ready for real shops yet.** There are no accounts. A shop is identified by a long random ID kept in the browser, and anyone with that ID can see its data.
- There is no limit on how many paid AI requests a visitor can make.
- Chargebacks, refunds with fees, and Excel files are not supported.
- **Delete my data** removes the shop's records from the database. Copies stay in Kafka until its own retention period ends.
- Questions, amounts and dates sent to the AI are kept by Anthropic for 30 days.
