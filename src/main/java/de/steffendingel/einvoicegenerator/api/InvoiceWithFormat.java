package de.steffendingel.einvoicegenerator.api;

import java.util.Objects;

/**
 * An invoice together with the format of its document: what is written, or what was read.
 *
 * @param invoice the invoice
 * @param format  the format of the document
 */
public record InvoiceWithFormat(Invoice invoice, InvoiceFormat format) {

    public InvoiceWithFormat {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Objects.requireNonNull(format, "format must not be null");
    }
}
