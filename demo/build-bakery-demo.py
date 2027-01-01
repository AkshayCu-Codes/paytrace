"""Builds the bakery demo: real sales from a French bakery, with made-up fees, payouts and bank lines.

The sales belong to their authors and may not be shared, so neither they nor the files made here are in Git.
Get them first:   pip install kagglehub
                  python -c "import kagglehub; print(kagglehub.dataset_download('matthieugimbert/french-bakery-daily-sales'))"
Then run:         python demo/build-bakery-demo.py "<folder>/Bakery sales.csv"
"""
import csv
import json
import random
import sys
from collections import defaultdict
from datetime import date, timedelta
from decimal import Decimal
from pathlib import Path

START = date(2021, 9, 1)
RANGES = {7: "1 week", 14: "2 weeks", 30: "1 month", 61: "2 months", 91: "3 months"}
# The day, counted from the start, whose payout gets each mistake.
MISTAKES = {2: "ENTRY_LEFT_OUT", 9: "REFUND_TAKEN_TWICE", 19: "NO_PAYOUT_FOUND", 44: "DUPLICATE_PAYOUT", 72: "CHARGEBACK_TAKEN_TWICE"}
CARD_SHARE = 0.6  # the file does not say who paid by card
OUT = Path(__file__).parent.parent / "web/public/samples/bakery"

rng = random.Random(2021)


def euros(cents):
    return f"{cents / 100:.2f}"


def payout_date(day):
    """Two working days later. Friday to Sunday arrive together on Tuesday."""
    return day + timedelta(days={0: 2, 1: 2, 2: 2, 3: 4, 4: 4, 5: 3, 6: 2}[day.weekday()])


def read_sales(path):
    tickets = defaultdict(Decimal)
    when = {}
    with open(path, encoding="utf-8-sig", newline="") as file:
        for row in csv.DictReader(file):
            day = date.fromisoformat(row["date"])
            if START <= day < START + timedelta(days=max(RANGES)):
                ticket = row["ticket_number"].split(".")[0]
                price = Decimal(row["unit_price"].replace("€", "").replace(",", ".").strip())
                tickets[ticket] += Decimal(row["Quantity"]) * price
                when[ticket] = (day, row["time"])
    days = defaultdict(list)
    for ticket, total in tickets.items():
        cents = int((total * 100).to_integral_value())
        if cents == 0 or rng.random() > CARD_SHARE:
            continue
        day, time = when[ticket]
        add(days[day], ticket, time, "charge" if cents > 0 else "refund", abs(cents))
    return days


def add(entries, ticket, time, kind, cents):
    fee = {"charge": round(cents * 0.014) + 10, "refund": 0, "dispute": 1500}[kind]
    fee = min(fee, cents) if kind == "charge" else fee
    entries.append({"id": f"txn_{ticket}", "time": time, "kind": kind, "cents": cents, "fee": fee,
                    "net": cents - fee if kind == "charge" else -cents - fee})


def sales_rows(days, last):
    yield ["balance_transaction_id", "created", "currency", "gross", "fee", "net", "reporting_category"]
    for day in sorted(d for d in days if d <= last):
        for e in sorted(days[day], key=lambda e: e["time"]):
            gross = e["cents"] if e["kind"] == "charge" else -e["cents"]
            yield [e["id"], f"{day} {e['time']}:00", "eur", euros(gross), euros(e["fee"]), euros(e["net"]), e["kind"]]


def bank_rows(deposits, last):
    lines = [(when, "HARBOUR PAY PAYOUT", cents) for covers, when, cents in deposits if covers <= last]
    until = max(when for when, _, _ in lines)
    day = START
    while day <= until:
        if day.day == 1:
            lines.append((day, "RENT", -145000))
        if day.weekday() == 4:
            lines.append((day, "WAGES", -rng.randrange(165000, 190000)))
        if day.weekday() == 1:
            lines.append((day, "FLOUR AND DAIRY SUPPLIES", -rng.randrange(28000, 46000)))
        if day.weekday() == 5:
            lines.append((day, "CASH LODGEMENT", rng.randrange(60, 110) * 1000))
        day += timedelta(days=1)
    yield ["Posted Account", " Posted Transactions Date", " Description", " Debit Amount", " Credit Amount", "Balance", "Transaction Type"]
    balance = 1250000
    for when, text, cents in sorted(lines):
        balance += cents
        yield ["123456-12345678", f"{when:%d/%m/%Y}", text, euros(-cents) if cents < 0 else "", euros(cents) if cents > 0 else "",
               euros(balance), "Debit" if cents < 0 else "Credit"]


def main(path):
    days = read_sales(path)
    on = {mistake: START + timedelta(days=n) for n, mistake in MISTAKES.items()}
    missing = [d for d in on.values() if not days[d]]
    if missing:
        sys.exit(f"The bakery was closed on {missing}")
    add(days[on["REFUND_TAKEN_TWICE"]], "R1", "12:40", "refund", 1850)
    add(days[START + timedelta(days=24)], "D1", "08:00", "dispute", 2380)  # taken correctly
    add(days[on["CHARGEBACK_TAKEN_TWICE"]], "D2", "08:00", "dispute", 3140)

    together = defaultdict(list)
    for day in sorted(days):
        if days[day]:
            together[payout_date(day)].append(day)
    deposits = []
    answers = []
    for when, covered in sorted(together.items()):
        entries = [e for d in covered for e in days[d]]
        due = sum(e["net"] for e in entries)
        paid = due
        again = False
        mistake = next((m for m, d in on.items() if d in covered), None)
        if mistake == "ENTRY_LEFT_OUT":
            nets = [e["net"] for e in entries]
            paid -= max(n for n in nets if nets.count(n) == 1)
        elif mistake == "REFUND_TAKEN_TWICE":
            paid -= 1850
        elif mistake == "CHARGEBACK_TAKEN_TWICE":
            paid -= 3140 + 1500
        elif mistake == "NO_PAYOUT_FOUND":
            paid = 0
        elif mistake == "DUPLICATE_PAYOUT":
            again = True
        if mistake:
            answers.append({"from": str(covered[0]), "to": str(covered[-1]), "cause": mistake,
                            "differenceCents": paid - due + (paid if again else 0)})
        if paid:
            deposits.append((covered[-1], when, paid))
        if again:
            deposits.append((covered[-1], when + timedelta(days=1), paid))

    OUT.mkdir(parents=True, exist_ok=True)
    ranges = []
    for length, label in RANGES.items():
        last = START + timedelta(days=length - 1)
        # Never cut through days that are paid together.
        while payout_date(last) == payout_date(last + timedelta(days=1)):
            last += timedelta(days=1)
        for name, rows in (("sales", sales_rows(days, last)), ("bank", bank_rows(deposits, last))):
            with open(OUT / f"{length}-{name}.csv", "w", newline="", encoding="utf-8") as file:
                csv.writer(file).writerows(rows)
        ranges.append({"days": length, "label": label, "sales": sum(len(v) for d, v in days.items() if d <= last),
                       "mistakes": [a for a in answers if a["to"] <= str(last)]})
        print(f"{label}: {ranges[-1]['sales']} card transactions up to {last}, {len(ranges[-1]['mistakes'])} mistakes")
    (OUT / "ranges.json").write_text(json.dumps(ranges, indent=1), encoding="utf-8")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
