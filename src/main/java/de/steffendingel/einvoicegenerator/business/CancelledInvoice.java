package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;

import java.util.Objects;

/**
 * A cancelled invoice with its cancellation, e.g. the one a new invoice replaces. The new invoice refers to the
 * invoice (BG-3); number and date of the cancellation are only used in its text ({@link ReplacementNote}).
 *
 * @param invoice      number and date of the cancelled invoice
 * @param cancellation number and date of its cancellation, not dated before the invoice
 */
public record CancelledInvoice(PrecedingInvoice invoice, PrecedingInvoice cancellation) {

    public CancelledInvoice {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Objects.requireNonNull(cancellation, "cancellation must not be null");
        if (cancellation.invoiceDate().isBefore(invoice.invoiceDate())) {
            throw new IllegalArgumentException("the cancellation must not be dated before the invoice: "
                    + cancellation.invoiceDate() + " < " + invoice.invoiceDate());
        }
    }
}
