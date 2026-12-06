package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import java.time.LocalDate;
import java.util.Objects;

/**
 * The invoice that an invoice refers to, e.g. the original invoice of a cancellation.
 *
 * @param invoiceNumber number of the preceding invoice (BT-25)
 * @param invoiceDate   issue date of the preceding invoice (BT-26)
 */
public record PrecedingInvoice(String invoiceNumber, LocalDate invoiceDate) {

    public PrecedingInvoice {
        requireText(invoiceNumber, "invoiceNumber");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
    }
}
