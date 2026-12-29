package io.github.akshaycu.paytrace;

import java.time.LocalDate;
import java.util.UUID;

public record LedgerEntry(UUID eventId, PaymentEvent.Type type, long amountCents, long feeCents, LocalDate businessDate) {}
