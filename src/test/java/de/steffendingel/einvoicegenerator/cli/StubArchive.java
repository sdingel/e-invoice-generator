package de.steffendingel.einvoicegenerator.cli;

import de.steffendingel.einvoicegenerator.archive.InvoiceArchive;
import de.steffendingel.einvoicegenerator.archive.NoSuchInvoiceException;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceReader;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Archive in memory for the dialog tests: stored files are given as location → invoice; the content of a file is
 * its location, which {@link #reader()} turns back into the invoice. Finding by customer or period returns all
 * stored files.
 */
final class StubArchive implements InvoiceArchive {

    /** Stored files: location → invoice, {@code null} for a file that cannot be read. */
    final Map<String, StoredInvoice> files = new LinkedHashMap<>();
    final List<Invoice> stored = new ArrayList<>();
    final List<Invoice> dryRuns = new ArrayList<>();

    void put(String location, StoredInvoice invoice) {
        files.put(location, invoice);
    }

    /** A file that is found but cannot be read, e.g. one that was not created by the tool. */
    void putUnreadable(String location) {
        files.put(location, null);
    }

    @Override
    public List<String> find(Customer customer, BillingPeriod period) {
        return List.copyOf(files.keySet());
    }

    @Override
    public List<String> find(BillingPeriod period) {
        return List.copyOf(files.keySet());
    }

    @Override
    public StoredFile read(String location) {
        return new StoredFile(location, location.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public StoredFile load(String number) throws IOException {
        for (Map.Entry<String, StoredInvoice> file : files.entrySet()) {
            if (file.getValue() != null && file.getValue().number().equals(number)) {
                return read(file.getKey());
            }
        }
        throw new NoSuchInvoiceException("no invoice with number " + number + " found in /invoices");
    }

    @Override
    public String store(Invoice invoice, byte[] eInvoice) {
        stored.add(invoice);
        return "/invoices/" + (invoice.isCancellation() ? "Stornorechnung " : "Rechnung ") + invoice.number() + ".pdf";
    }

    @Override
    public String storeDryRun(Invoice invoice, byte[] eInvoice) {
        dryRuns.add(invoice);
        return "/invoices/" + (invoice.isCancellation() ? "Stornorechnung " : "Rechnung ") + invoice.number()
                + "-dry-run.pdf";
    }

    /** Reads the invoices back from the files of this archive. */
    EInvoiceReader reader() {
        return eInvoice -> {
            StoredInvoice invoice = files.get(new String(eInvoice, StandardCharsets.UTF_8));
            if (invoice == null) {
                throw new IOException("the PDF contains no e-invoice XML");
            }
            return invoice;
        };
    }
}
