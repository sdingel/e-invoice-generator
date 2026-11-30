package de.steffendingel.einvoicegenerator.archive;

import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;

import java.io.IOException;
import java.util.Optional;

/**
 * Step ⑩: stores finished e-invoices.
 */
public interface InvoiceArchive {

    /**
     * Looks for an invoice that was already stored for the same customer and billing period, as a
     * warning about double billing. Dry runs are not invoices and are ignored.
     *
     * @return where the existing invoice is stored, or empty
     */
    Optional<String> findExisting(Customer customer, BillingPeriod period) throws IOException;

    /**
     * Stores the e-invoice. Never overwrites an existing file.
     *
     * @return where the invoice was stored
     * @throws IOException if the target already exists, the invoice number is already used by another invoice
     *                     (dry runs are ignored) or it cannot be written
     */
    String store(Invoice invoice, byte[] eInvoice) throws IOException;

    /**
     * Stores the e-invoice of a dry run, marked so that it is never taken for an invoice. Replaces an earlier
     * dry run of the same invoice; the invoice number is not checked against other invoices.
     *
     * @return where the dry run was stored
     * @throws IOException if it cannot be written
     */
    String storeDryRun(Invoice invoice, byte[] eInvoice) throws IOException;
}
