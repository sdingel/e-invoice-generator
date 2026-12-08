package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Stores finished e-invoices, and finds and loads them again by their number or billing period.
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
     * Finds all stored invoices and cancellations for this billing period, of any customer, e.g. for the warning
     * about double billing or to find the cancellation of an invoice. Dry runs are ignored. The files are not read;
     * see {@link #read}.
     *
     * @return where the files are stored, sorted; may contain files that are not what their names say
     */
    List<String> find(BillingPeriod period) throws IOException;

    /**
     * Reads a file found by {@link #find}.
     *
     * @param location where it is stored, as returned by {@link #find}
     * @throws IOException if it cannot be read
     */
    StoredFile read(String location) throws IOException;

    /**
     * Where the invoice or cancellation with this number is stored, e.g. to check that the number of a dry run is
     * not used yet. Dry runs are ignored.
     *
     * @return where it is stored (the first, if there is more than one), or empty if the number is not used
     * @throws IOException if the stored files cannot be listed
     */
    Optional<String> findNumber(String number) throws IOException;

    /**
     * Stores the e-invoice. Never overwrites an existing file.
     *
     * @return where the invoice was stored
     * @throws IOException if the target already exists, the invoice number is already used by another invoice
     *                     (dry runs are ignored) or it cannot be written
     */
    String store(PreparedInvoice invoice, byte[] eInvoice) throws IOException;

    /**
     * Stores the e-invoice of a dry run, marked so that it is never taken for an invoice. Replaces an earlier
     * dry run of the same invoice; the invoice number is not checked against other invoices.
     *
     * @return where the dry run was stored
     * @throws IOException if it cannot be written
     */
    String storeDryRun(PreparedInvoice invoice, byte[] eInvoice) throws IOException;

    /**
     * Loads the stored e-invoice with this number. Dry runs are ignored.
     *
     * @throws NoSuchInvoiceException if there is no such invoice
     * @throws IOException            if there is more than one, or it cannot be read
     */
    StoredFile load(String number) throws IOException;
}
