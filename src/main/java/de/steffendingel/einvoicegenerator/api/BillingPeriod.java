package de.steffendingel.einvoicegenerator.api;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;

/**
 * Service period of an invoice (both days inclusive).
 *
 * @param from first day (BT-73)
 * @param to   last day (BT-74), not before {@code from}
 */
public record BillingPeriod(LocalDate from, LocalDate to) {

    public BillingPeriod {
        Objects.requireNonNull(from, "from must not be null");
        Objects.requireNonNull(to, "to must not be null");
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to: " + from + " > " + to);
        }
    }

    /**
     * The whole month.
     *
     * @param month the month
     * @return the period from the first to the last day of the month
     */
    public static BillingPeriod of(YearMonth month) {
        return new BillingPeriod(month.atDay(1), month.atEndOfMonth());
    }

    /**
     * Default period: the whole month before the invoice date (January → December of the previous year).
     *
     * @param invoiceDate the invoice date
     * @return the whole month before the month of the invoice date
     */
    public static BillingPeriod previousMonthOf(LocalDate invoiceDate) {
        return of(YearMonth.from(invoiceDate).minusMonths(1));
    }
}
