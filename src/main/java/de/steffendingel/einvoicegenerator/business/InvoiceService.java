package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Checks;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.Seller;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The business flow of an invoice: build the model ({@link #prepare}, {@link #prepareCancellation}), write it as
 * ZUGFeRD through the {@link InvoiceCodec} interface, store it and use up the invoice number ({@link #generate}).
 * Knows neither ZUGFeRD nor XML; the codec is passed in when the application starts.
 *
 * <p>Rules:
 * <ul>
 *   <li>The invoice number is used up last, after the invoice was stored.</li>
 *   <li>Nothing is written before the codec has written and checked the invoice: if it finds a problem, no file is
 *       stored and the invoice number stays free.</li>
 *   <li>A dry run ({@link #generateDryRun}) creates the invoice that the next real run would create, except for the
 *       prefix of its number (e.g. "ENTWURF-302", see {@link #dryRunPrefix}), so that it cannot be taken for a real
 *       invoice; it is stored as a dry run and leaves the invoice number unused. Whether it is a dry run is decided
 *       when preparing, as the number is part of the model.</li>
 * </ul>
 *
 * <p>{@link #loadInvoice} reads a stored invoice back through the same codec; {@link #findExisting} and
 * {@link #findCancellation} read the stored files of a billing period to check for double billing, earlier
 * cancellations and the cancelled invoices a new invoice can replace.
 */
public final class InvoiceService {

    /**
     * A stored file and the invoice read from it.
     *
     * @param location where it is stored
     */
    public record StoredFileContent(String location, Invoice invoice) {

        public StoredFileContent {
            Objects.requireNonNull(location, "location must not be null");
            Objects.requireNonNull(invoice, "invoice must not be null");
        }
    }

    /**
     * A stored file that could not be read, e.g. one that was not created by this tool.
     *
     * @param location where it is stored
     * @param reason   why it could not be read
     */
    public record UnreadableFile(String location, String reason) {

        public UnreadableFile {
            Objects.requireNonNull(location, "location must not be null");
            Objects.requireNonNull(reason, "reason must not be null");
        }
    }

    /**
     * A cancelled invoice that was already replaced by a new invoice.
     *
     * @param cancelled         the cancelled invoice with its cancellation
     * @param replacementNumber the number of the invoice that replaces it
     */
    public record ReplacedInvoice(CancelledInvoice cancelled, String replacementNumber) {

        public ReplacedInvoice {
            Objects.requireNonNull(cancelled, "cancelled must not be null");
            Objects.requireNonNull(replacementNumber, "replacementNumber must not be null");
        }
    }

    /**
     * The stored invoices for a customer and billing period (see {@link #findExisting}), each in the order of the
     * stored files.
     *
     * @param notCancelled where the invoices are stored that were not cancelled: a new invoice could bill twice
     * @param cancelled    the invoices that were cancelled and not replaced yet: a new invoice can replace one
     * @param replaced     the invoices that were cancelled and already replaced
     * @param unreadable   files that could not be read; each of them could be an invoice that was not cancelled
     */
    public record ExistingInvoices(List<String> notCancelled, List<CancelledInvoice> cancelled,
                                   List<ReplacedInvoice> replaced, List<UnreadableFile> unreadable) {

        public ExistingInvoices {
            notCancelled = List.copyOf(notCancelled);
            cancelled = List.copyOf(cancelled);
            replaced = List.copyOf(replaced);
            unreadable = List.copyOf(unreadable);
        }
    }

    /**
     * The result of {@link #findCancellation}.
     *
     * @param cancellation the stored cancellation of the invoice, if there is one
     * @param unreadable   files that could not be read; each of them could be the cancellation
     */
    public record CancellationSearch(Optional<StoredFileContent> cancellation, List<UnreadableFile> unreadable) {

        public CancellationSearch {
            Objects.requireNonNull(cancellation, "cancellation must not be null");
            unreadable = List.copyOf(unreadable);
        }
    }

    /**
     * The result of {@link #findPrevious}: the stored invoice or cancellation with the number before the next one,
     * or why it cannot be read (exactly one of them).
     *
     * @param number     the number before the next one
     * @param invoice    the invoice or cancellation with this number
     * @param unreadable why it cannot be read (e.g. more than one file with the number, or not an invoice of this
     *                   tool)
     */
    public record PreviousInvoice(String number, Optional<Invoice> invoice, Optional<String> unreadable) {

        public PreviousInvoice {
            Objects.requireNonNull(number, "number must not be null");
            Objects.requireNonNull(invoice, "invoice must not be null");
            Objects.requireNonNull(unreadable, "unreadable must not be null");
            if (invoice.isPresent() == unreadable.isPresent()) {
                throw new IllegalArgumentException("exactly one of invoice and unreadable must be present");
            }
        }
    }

    /** Prefix of the invoice number in a dry run, used when {@code dryRunPrefix} is not configured. */
    public static final String DEFAULT_DRY_RUN_PREFIX = "ENTWURF-";

    private final InvoiceNumberSource numbers;
    private final InvoiceFactory factory;
    private final InvoiceCodec codec;
    private final InvoiceArchive archive;
    private final String dryRunPrefix;

    /** With the {@link #DEFAULT_DRY_RUN_PREFIX}. */
    public InvoiceService(InvoiceNumberSource numbers, InvoiceFactory factory, InvoiceCodec codec,
                          InvoiceArchive archive) {
        this(numbers, factory, codec, archive, DEFAULT_DRY_RUN_PREFIX);
    }

    /**
     * @param codec        writes and reads the invoices as {@link InvoiceFormat#ZUGFERD}
     * @param dryRunPrefix the prefix of the invoice number in a dry run, e.g. "ENTWURF-" (the separator is part of
     *                     it); not blank, so that a dry run is always recognizable
     */
    public InvoiceService(InvoiceNumberSource numbers, InvoiceFactory factory, InvoiceCodec codec,
                          InvoiceArchive archive, String dryRunPrefix) {
        this.numbers = Objects.requireNonNull(numbers, "numbers must not be null");
        this.factory = Objects.requireNonNull(factory, "factory must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
        this.archive = Objects.requireNonNull(archive, "archive must not be null");
        Checks.requireText(dryRunPrefix, "dryRunPrefix");
        this.dryRunPrefix = dryRunPrefix;
    }

    /** The prefix of the invoice number in a dry run, e.g. "ENTWURF-". */
    public String dryRunPrefix() {
        return dryRunPrefix;
    }

    /**
     * Checks for double billing and finds the cancelled invoices a new invoice can replace: reads all stored files
     * of the billing period (both file name templates, no dry runs), keeps those whose buyer has the customer number
     * of the customer and sorts out the invoices that were cancelled, and among them those that were already
     * replaced (an invoice of the customer refers to them). The customer number identifies the customer, so an
     * invoice is found even if the customer's name has changed since.
     *
     * @return the invoices of the customer that are not cancelled, those that are cancelled and not replaced, those
     *         that are replaced, and all files of the period that could not be read (each of them could be an
     *         invoice of the customer)
     * @throws IOException if the stored files cannot be listed
     */
    public ExistingInvoices findExisting(Customer customer, BillingPeriod period) throws IOException {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(period, "period must not be null");
        StoredFiles files = readAll(archive.find(period));
        List<StoredFileContent> ofCustomer = files.read().stream()
                .filter(file -> customer.isBuyerOf(file.invoice()))
                .toList();
        List<StoredFileContent> cancellations = ofCustomer.stream().filter(file -> file.invoice().isCancellation())
                .toList();
        List<Invoice> invoices = ofCustomer.stream().map(StoredFileContent::invoice)
                .filter(invoice -> !invoice.isCancellation()).toList();
        List<String> notCancelled = new ArrayList<>();
        List<CancelledInvoice> cancelled = new ArrayList<>();
        List<ReplacedInvoice> replaced = new ArrayList<>();
        for (StoredFileContent file : ofCustomer) {
            Invoice invoice = file.invoice();
            if (invoice.isCancellation()) {
                continue;
            }
            Optional<StoredFileContent> cancellation = cancellationOf(invoice, cancellations);
            if (cancellation.isEmpty()) {
                notCancelled.add(file.location());
                continue;
            }
            CancelledInvoice withCancellation = new CancelledInvoice(precedingInvoice(invoice),
                    precedingInvoice(cancellation.get().invoice()));
            Optional<Invoice> replacement = invoices.stream()
                    .filter(other -> other.precedingInvoice() != null
                            && other.precedingInvoice().invoiceNumber().equals(invoice.invoiceNumber()))
                    .findFirst();
            if (replacement.isPresent()) {
                replaced.add(new ReplacedInvoice(withCancellation, replacement.get().invoiceNumber()));
            } else {
                cancelled.add(withCancellation);
            }
        }
        return new ExistingInvoices(notCancelled, cancelled, replaced, files.unreadable());
    }

    private static PrecedingInvoice precedingInvoice(Invoice invoice) {
        return new PrecedingInvoice(invoice.invoiceNumber(), invoice.invoiceDate());
    }

    /**
     * Looks for a stored cancellation of this invoice: reads all stored files of its billing period, of any
     * customer (both file name templates, no dry runs), so that it is also found if the customer's name has
     * changed since.
     *
     * @return the cancellation, if there is one, and the files that could not be read
     * @throws IOException if the stored files cannot be listed
     */
    public CancellationSearch findCancellation(Invoice original) throws IOException {
        Objects.requireNonNull(original, "original must not be null");
        StoredFiles files = readAll(archive.find(original.period()));
        return new CancellationSearch(cancellationOf(original, files.read()), files.unreadable());
    }

    private static Optional<StoredFileContent> cancellationOf(Invoice invoice, List<StoredFileContent> files) {
        return files.stream()
                .filter(file -> file.invoice().isCancellation())
                .filter(file -> file.invoice().precedingInvoice().invoiceNumber().equals(invoice.invoiceNumber()))
                .findFirst();
    }

    private record StoredFiles(List<StoredFileContent> read, List<UnreadableFile> unreadable) {}

    /**
     * Reads every file; a file that cannot be read is reported, not an error. This includes an unexpected
     * {@link RuntimeException} while reading a single file.
     */
    private StoredFiles readAll(List<String> locations) {
        List<StoredFileContent> read = new ArrayList<>();
        List<UnreadableFile> unreadable = new ArrayList<>();
        for (String location : locations) {
            InvoiceArchive.StoredFile file;
            try {
                file = archive.read(location);
            } catch (IOException e) {
                unreadable.add(new UnreadableFile(location, Objects.requireNonNullElse(e.getMessage(),
                        e.getClass().getSimpleName())));
                continue;
            }
            try {
                read.add(new StoredFileContent(location, readZugferd(file.eInvoice())));
            } catch (InvoiceValidationException e) {
                unreadable.add(new UnreadableFile(location, e.getMessage()));
            } catch (RuntimeException e) {
                // e.g. from PDFBox for a damaged PDF: one foreign file must never block the tool
                unreadable.add(new UnreadableFile(location, unexpected(e)));
            }
        }
        return new StoredFiles(read, unreadable);
    }

    /** The reason for an unexpected error while reading a file, e.g. from PDFBox for a damaged PDF. */
    private static String unexpected(RuntimeException e) {
        return "unexpected error: " + e.getClass().getSimpleName()
                + (e.getMessage() == null ? "" : ": " + e.getMessage());
    }

    /** Reads an invoice that this tool has stored: a ZUGFeRD invoice. */
    private Invoice readZugferd(byte[] content) throws InvoiceValidationException {
        InvoiceWithFormat read = codec.readInvoice(content);
        if (read.format() != InvoiceFormat.ZUGFERD) {
            throw new InvoiceValidationException("not a ZUGFeRD invoice but " + read.format());
        }
        return read.invoice();
    }

    /**
     * Loads the stored invoice with this number and reads it (dry runs are ignored). The invoice is not validated
     * again.
     *
     * @throws NoSuchInvoiceException     if there is no such invoice
     * @throws IOException                if there is more than one or it cannot be read
     * @throws InvoiceValidationException if it is not an invoice of this tool, reading it fails unexpectedly or it
     *                                    contains another number (a file that matches only by its name); the
     *                                    message names the file
     */
    public Invoice loadInvoice(String number) throws IOException, InvoiceValidationException {
        Objects.requireNonNull(number, "number must not be null");
        InvoiceArchive.StoredFile file = archive.load(number);
        Invoice invoice;
        try {
            invoice = readZugferd(file.eInvoice());
        } catch (InvoiceValidationException e) {
            throw new InvoiceValidationException("cannot read " + file.location() + ": " + e.getMessage(), e);
        } catch (RuntimeException e) {
            // e.g. from PDFBox for a damaged PDF: an input problem like the others, not a bug of the tool
            throw new InvoiceValidationException("cannot read " + file.location() + ": " + unexpected(e), e);
        }
        if (!invoice.invoiceNumber().equals(number)) {
            throw new InvoiceValidationException(file.location() + " contains invoice number "
                    + invoice.invoiceNumber() + ", not " + number);
        }
        return invoice;
    }

    /**
     * Loads the stored invoice or cancellation with the number before the next one (both use the same counter), so
     * that the dialog can check that the dates follow the order of the numbers. Dry runs are ignored.
     *
     * @return the invoice or cancellation, or why it cannot be read; empty if there is no such file (e.g. before the
     *         first invoice created with this tool) or no previous number (the next number is 1)
     * @throws IOException if the invoice counter cannot be read
     */
    public Optional<PreviousInvoice> findPrevious() throws IOException {
        long next;
        try {
            next = Long.parseLong(numbers.peekNext());
        } catch (NumberFormatException e) {
            return Optional.empty(); // not a number of FileInvoiceNumberSource: no previous number
        }
        if (next <= 1) {
            return Optional.empty();
        }
        String number = String.valueOf(next - 1);
        try {
            return Optional.of(new PreviousInvoice(number, Optional.of(loadInvoice(number)), Optional.empty()));
        } catch (NoSuchInvoiceException e) {
            return Optional.empty();
        } catch (IOException | InvoiceValidationException e) {
            return Optional.of(new PreviousInvoice(number, Optional.empty(), Optional.of(Objects.requireNonNullElse(
                    e.getMessage(), e.getClass().getSimpleName()))));
        }
    }

    /**
     * The seller from the current configuration, with bank details; a cancellation gets it (without bank details)
     * instead of the seller of the original.
     */
    public Seller seller() {
        return factory.seller();
    }

    /**
     * Takes the next invoice number (without using it up) and builds the invoice.
     *
     * @param dryRun whether the invoice is for {@link #generateDryRun}: its number then has the
     *               {@link #dryRunPrefix}
     * @throws IllegalArgumentException if the model rejects the invoice, e.g. a payment reference that is too long
     */
    public PreparedInvoice prepare(InvoiceRequest request, boolean dryRun) throws IOException {
        Objects.requireNonNull(request, "request must not be null");
        return new PreparedInvoice(request.customer(), factory.create(request, number(dryRun)));
    }

    /** The next invoice number, with the prefix in a dry run. */
    private String number(boolean dryRun) throws IOException {
        return (dryRun ? dryRunPrefix : "") + numbers.peekNext();
    }

    /**
     * Takes the next invoice number (without using it up, the same counter as for invoices) and builds the full
     * cancellation of the original invoice.
     *
     * @param original         the invoice to cancel, e.g. from {@link #loadInvoice}
     * @param customer         the customer of the original, from the current configuration
     * @param cancellationDate the date of the cancellation, not before the date of the original
     * @param reason           why the invoice is cancelled, optional ({@code null} or blank for none)
     * @param dryRun           whether the cancellation is for {@link #generateDryRun}: its number then has the
     *                         {@link #dryRunPrefix}
     * @throws IllegalArgumentException if the original is itself a cancellation or the date is before it
     */
    public PreparedInvoice prepareCancellation(Invoice original, Customer customer, LocalDate cancellationDate,
                                               String reason, boolean dryRun) throws IOException {
        Objects.requireNonNull(original, "original must not be null");
        return new PreparedInvoice(customer, factory.createCancellation(original, customer, cancellationDate,
                reason, number(dryRun)));
    }

    /**
     * Writes the invoice (or cancellation) as ZUGFeRD, stores it and uses up the invoice number.
     *
     * @return where the invoice was stored
     * @throws InvoiceValidationException if the codec finds a problem in the invoice; nothing was stored
     * @throws IOException                if the invoice number is no longer the next one or a file cannot be
     *                                    written; the message says whether the invoice was stored
     */
    public String generate(PreparedInvoice prepared) throws InvoiceValidationException, IOException {
        byte[] eInvoice = write(prepared, false);
        String stored = archive.store(prepared, eInvoice);
        String number = prepared.invoice().invoiceNumber();
        try {
            numbers.markUsed(number);
        } catch (IOException e) {
            throw new IOException("the invoice was stored as " + stored + ", but the invoice counter could not be"
                    + " updated: " + e.getMessage() + ". Set it to the next number by hand.", e);
        }
        return stored;
    }

    /**
     * Dry run of {@link #generate}: writes the invoice, prepared as a dry run (its number has the
     * {@link #dryRunPrefix}), with all checks and stores it as a dry run; the invoice number stays unused. Like a
     * real run, it fails if its number without the prefix is already used by a stored invoice or cancellation.
     *
     * @return where the dry run was stored
     * @throws InvoiceValidationException if the codec finds a problem in the invoice; nothing was stored
     * @throws IOException                if the invoice number is no longer the next one, is already used or the
     *                                    file cannot be written
     * @throws IllegalArgumentException   if the invoice was not prepared as a dry run
     */
    public String generateDryRun(PreparedInvoice prepared) throws InvoiceValidationException, IOException {
        byte[] eInvoice = write(prepared, true);
        // as generate does when storing, so that the dry run fails where the real run would
        String number = numberWithoutDryRunPrefix(prepared, true);
        Optional<String> sameNumber = archive.findNumber(number);
        if (sameNumber.isPresent()) {
            throw new IOException("invoice number " + number + " is already used: " + sameNumber.get()
                    + ". Is the invoice counter file correct?");
        }
        return archive.storeDryRun(prepared, eInvoice);
    }

    /**
     * The number of the invoice without the prefix of a dry run, e.g. "302" for "ENTWURF-302".
     *
     * @throws IllegalArgumentException if a dry run has no prefix (not prepared as a dry run)
     */
    public String numberWithoutDryRunPrefix(PreparedInvoice prepared, boolean dryRun) {
        String number = prepared.invoice().invoiceNumber();
        if (!dryRun) {
            return number;
        }
        if (!number.startsWith(dryRunPrefix)) {
            throw new IllegalArgumentException("invoice " + number + " was not prepared as a dry run (no prefix \""
                    + dryRunPrefix + "\")");
        }
        return number.substring(dryRunPrefix.length());
    }

    /**
     * Writes the ZUGFeRD invoice, after checking that the number (without the prefix of a dry run) is still the next
     * one.
     */
    private byte[] write(PreparedInvoice prepared, boolean dryRun) throws InvoiceValidationException, IOException {
        Objects.requireNonNull(prepared, "prepared must not be null");
        // Another invoice may have been created between prepare and the confirmation
        String number = numberWithoutDryRunPrefix(prepared, dryRun);
        String next = numbers.peekNext();
        if (!next.equals(number)) {
            throw new IOException("invoice number " + number + " is no longer the next number (now " + next
                    + "); please start again");
        }
        return codec.writeInvoice(new InvoiceWithFormat(prepared.invoice(), InvoiceFormat.ZUGFERD));
    }
}
