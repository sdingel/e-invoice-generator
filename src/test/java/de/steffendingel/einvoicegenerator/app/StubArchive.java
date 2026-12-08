package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.business.InvoiceArchive;
import de.steffendingel.einvoicegenerator.business.NoSuchInvoiceException;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Archive in memory for the dialog tests: stored files are given as location → invoice; the content of a file is
 * its location, which {@link #codec()} turns back into the invoice. Finding by period returns all
 * stored files.
 */
final class StubArchive implements InvoiceArchive {

    /** Stored files: location → invoice, {@code null} for a file that cannot be read. */
    final Map<String, Invoice> files = new LinkedHashMap<>();
    final List<PreparedInvoice> stored = new ArrayList<>();
    final List<PreparedInvoice> dryRuns = new ArrayList<>();
    /** The invoices the codec has written. */
    final List<Invoice> written = new ArrayList<>();
    /**
     * Files that {@link #load} finds by their number but that cannot be read; not found by {@link #find}, so that
     * they do not disturb the other checks: number → location.
     */
    final Map<String, String> unreadableByNumber = new LinkedHashMap<>();
    /** The findings the codec reports when writing (one per line), or {@code null} for none. */
    String findings;

    void put(String location, Invoice invoice) {
        files.put(location, invoice);
    }

    /** A file that is found but cannot be read, e.g. one that was not created by the tool. */
    void putUnreadable(String location) {
        files.put(location, null);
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
        if (unreadableByNumber.containsKey(number)) {
            return read(unreadableByNumber.get(number));
        }
        for (Map.Entry<String, Invoice> file : files.entrySet()) {
            if (file.getValue() != null && file.getValue().invoiceNumber().equals(number)) {
                return read(file.getKey());
            }
        }
        throw new NoSuchInvoiceException("no invoice with number " + number + " found in /invoices");
    }

    @Override
    public Optional<String> findNumber(String number) {
        if (unreadableByNumber.containsKey(number)) {
            return Optional.of(unreadableByNumber.get(number));
        }
        return files.entrySet().stream()
                .filter(file -> file.getValue() != null && file.getValue().invoiceNumber().equals(number))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    @Override
    public String store(PreparedInvoice invoice, byte[] eInvoice) {
        stored.add(invoice);
        return location(invoice.invoice(), "");
    }

    @Override
    public String storeDryRun(PreparedInvoice invoice, byte[] eInvoice) {
        dryRuns.add(invoice);
        return location(invoice.invoice(), "-dry-run");
    }

    private static String location(Invoice invoice, String suffix) {
        return "/invoices/" + (invoice.isCancellation() ? "Stornorechnung " : "Rechnung ") + invoice.invoiceNumber()
                + suffix + ".pdf";
    }

    /** Writes the invoices (or reports {@link #findings}) and reads them back from the files of this archive. */
    InvoiceCodec codec() {
        return new InvoiceCodec() {
            @Override
            public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
                written.add(invoiceWithFormat.invoice());
                if (findings != null) {
                    throw new InvoiceValidationException(findings);
                }
                return "ZUGFeRD".getBytes(StandardCharsets.UTF_8);
            }

            @Override
            public InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException {
                Invoice invoice = files.get(new String(input, StandardCharsets.UTF_8));
                if (invoice == null) {
                    throw new InvoiceValidationException("the PDF contains no embedded factur-x.xml");
                }
                return new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD);
            }
        };
    }
}
