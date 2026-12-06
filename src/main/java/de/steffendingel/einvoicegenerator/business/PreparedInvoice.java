package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.Invoice;

import java.util.Objects;

/**
 * An invoice or cancellation that is calculated and waits for confirmation, together with the customer it is
 * for: the invoice model is what the layers write, the customer is needed to store it (e.g. its short name in the
 * file name).
 *
 * @param customer the customer from the configuration
 * @param invoice  the invoice; its buyer is the customer (same customer number)
 */
public record PreparedInvoice(Customer customer, Invoice invoice) {

    public PreparedInvoice {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(invoice, "invoice must not be null");
        if (!customer.customerNumber().equals(invoice.buyer().customerNumber())) {
            throw new IllegalArgumentException("the buyer of invoice " + invoice.invoiceNumber()
                    + " has the customer number " + invoice.buyer().customerNumber() + ", not the one of customer "
                    + customer.id() + " (" + customer.customerNumber() + ")");
        }
    }
}
