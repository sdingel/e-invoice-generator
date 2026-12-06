package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.api.Checks.requirePositiveWithTwoDecimals;
import static de.steffendingel.einvoicegenerator.model.References.requireAnswered;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Input from the dialog that an invoice is calculated from.
 *
 * @param hours      worked hours, at most two decimals (e.g. 37.5 or 37.25)
 * @param references the references on this invoice (answered in the dialog, never {@link References#ASK})
 */
public record InvoiceRequest(Customer customer, BillingPeriod period, BigDecimal hours, LocalDate invoiceDate,
                             References references) {

    public InvoiceRequest {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(period, "period must not be null");
        requirePositiveWithTwoDecimals(hours, "hours");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        references = requireAnswered(references);
    }
}
