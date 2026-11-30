package de.steffendingel.einvoicegenerator.archive;

import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;

import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Step ⑩: stores finished e-invoices, and loads them again by their number.
 */
public interface InvoiceArchive {

    /**
     * A stored e-invoice.
     *
     * @param location where it is stored, e.g. the path of the file, for messages
     * @param eInvoice the content of the file
     */
    record StoredFile(String location, byte[] eInvoice) {

        public StoredFile {
            Objects.requireNonNull(location, "location must not be null");
            Objects.requireNonNull(eInvoice, "eInvoice must not be null");
            eInvoice = eInvoice.clone();
        }

        /** Returns a copy, so the content cannot be changed from outside. */
        @Override
        public byte[] eInvoice() {
            return eInvoice.clone();
        }

        // Records compare arrays by reference; compare the content instead.

        @Override
        public boolean equals(Object other) {
            return other instanceof StoredFile that && location.equals(that.location)
                    && Arrays.equals(eInvoice, that.eInvoice);
        }

        @Override
        public int hashCode() {
            return Objects.hash(location, Arrays.hashCode(eInvoice));
        }

        @Override
        public String toString() {
            return "StoredFile[location=" + location + ", eInvoice=" + eInvoice.length + " bytes]";
        }
    }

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

    /**
     * Loads the stored e-invoice with this number. Dry runs are ignored.
     *
     * @throws IOException if there is no such invoice, more than one, or it cannot be read
     */
    StoredFile load(String number) throws IOException;
}
