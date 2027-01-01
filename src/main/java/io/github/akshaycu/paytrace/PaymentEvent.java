package io.github.akshaycu.paytrace;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/** Money is held in whole cents, never as a floating-point number. */
public record PaymentEvent(
        @NotNull UUID eventId,
        @NotBlank String merchantId,
        @NotNull Type type,
        @Positive long amountCents,
        @PositiveOrZero long feeCents,
        @NotNull @Pattern(regexp = "[A-Z]{3}") String currency,
        @NotNull LocalDate businessDate,
        @Size(max = 100) String reference) {

    public enum Type { PAYMENT, REFUND, CHARGEBACK, PAYOUT }

    @JsonIgnore
    @AssertTrue(message = "only payments and chargebacks carry a fee, and a payment's fee cannot exceed its amount")
    public boolean isFeeValid() {
        return switch (type) {
            case PAYMENT -> feeCents <= amountCents;
            case CHARGEBACK -> true; // a flat fee, often more than a small sale
            case REFUND, PAYOUT -> feeCents == 0;
            case null -> true; // reported by @NotNull
        };
    }
}
