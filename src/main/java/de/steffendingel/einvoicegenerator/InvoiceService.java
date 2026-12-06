package de.steffendingel.einvoicegenerator;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.archive.InvoiceArchive;
import de.steffendingel.einvoicegenerator.archive.NoSuchInvoiceException;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceReader;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceValidator;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceXmlEmbedder;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceXmlGenerator;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.html.InvoiceHtmlRenderer;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.model.ValidationResult;
import de.steffendingel.einvoicegenerator.numbering.InvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.HtmlToPdfConverter;
import de.steffendingel.einvoicegenerator.pdf.PdfAValidator;
import de.steffendingel.einvoicegenerator.pdf.PdfPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfTextVerifier;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Runs the steps ① to ⑪ of the README diagram. Knows only the interfaces of the steps; the
 * implementations are passed in when the application starts.
 *
 * <p>Nothing is written before all checks (④, ⑥, ⑨) have passed: if a step fails, no file is stored
 * and the invoice number is not used up.
 *
 * <p>A dry run ({@link #generateDryRun}) creates exactly the invoice that the next real run would create,
 * stores it as a dry run and leaves the invoice number unused.
 *
 * <p>{@link #loadInvoice} reads a stored invoice back, outside the steps ① to ⑪; {@link #findExisting} and
 * {@link #findCancellation} read the stored files of a billing period to check for double billing and earlier
 * cancellations.
 *
 * <p>A cancellation is prepared with {@link #prepareCancellation} and then created like an invoice with
 * {@link #generate} or {@link #generateDryRun}. It has no timesheets, so step ⑤ is skipped and not reported.
 */
public final class InvoiceService {

    /** Receives a call for every step that was completed, e.g. to show progress in the dialog. */
    @FunctionalInterface
    public interface ProgressListener {
        void completed(Step step);
    }

    /**
     * A stored file and the invoice read from it.
     *
     * @param location where it is stored
     */
    public record StoredFileContent(String location, StoredInvoice invoice) {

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
     * An invoice that was cancelled.
     *
     * @param number             the number of the invoice
     * @param cancellationNumber the number of its cancellation
     */
    public record CancelledInvoice(String number, String cancellationNumber) {

        public CancelledInvoice {
            Objects.requireNonNull(number, "number must not be null");
            Objects.requireNonNull(cancellationNumber, "cancellationNumber must not be null");
        }
    }

    /**
     * The stored invoices for a customer and billing period (see {@link #findExisting}).
     *
     * @param notCancelled where the invoices are stored that were not cancelled: a new invoice could bill twice
     * @param cancelled    the invoices that were cancelled
     * @param unreadable   files that could not be read; each of them could be an invoice that was not cancelled
     */
    public record ExistingInvoices(List<String> notCancelled, List<CancelledInvoice> cancelled,
                                   List<UnreadableFile> unreadable) {

        public ExistingInvoices {
            notCancelled = List.copyOf(notCancelled);
            cancelled = List.copyOf(cancelled);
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

    /** An empty page that a timesheet is appended to on trial (see {@link #checkTimesheet}). */
    private static final String EMPTY_PAGE = "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Check</title>"
            + "</head><body></body></html>";

    private final InvoiceNumberSource numbers;
    private final InvoiceCalculator calculator;
    private final InvoiceHtmlRenderer htmlRenderer;
    private final HtmlToPdfConverter pdfConverter;
    private final PdfTextVerifier textVerifier;
    private final DisplayFormat format;
    private final PdfPageAppender pageAppender;
    private final PdfAValidator pdfAValidator;
    private final EInvoiceXmlGenerator xmlGenerator;
    private final EInvoiceXmlEmbedder xmlEmbedder;
    private final EInvoiceValidator eInvoiceValidator;
    private final InvoiceArchive archive;
    private final EInvoiceReader reader;

    private byte[] emptyPage;

    /**
     * The parameters follow the order of the steps.
     *
     * @param format the formats of the invoice, for the texts that the text check (step ④) expects
     * @param reader reads stored invoices back (not one of the steps)
     */
    public InvoiceService(InvoiceNumberSource numbers, InvoiceCalculator calculator, InvoiceHtmlRenderer htmlRenderer,
                          HtmlToPdfConverter pdfConverter, PdfTextVerifier textVerifier, DisplayFormat format,
                          PdfPageAppender pageAppender,
                          PdfAValidator pdfAValidator, EInvoiceXmlGenerator xmlGenerator, EInvoiceXmlEmbedder xmlEmbedder,
                          EInvoiceValidator eInvoiceValidator, InvoiceArchive archive,
                          EInvoiceReader reader) {
        this.numbers = Objects.requireNonNull(numbers, "numbers must not be null");
        this.calculator = Objects.requireNonNull(calculator, "calculator must not be null");
        this.htmlRenderer = Objects.requireNonNull(htmlRenderer, "htmlRenderer must not be null");
        this.pdfConverter = Objects.requireNonNull(pdfConverter, "pdfConverter must not be null");
        this.textVerifier = Objects.requireNonNull(textVerifier, "textVerifier must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.pageAppender = Objects.requireNonNull(pageAppender, "pageAppender must not be null");
        this.pdfAValidator = Objects.requireNonNull(pdfAValidator, "pdfAValidator must not be null");
        this.xmlGenerator = Objects.requireNonNull(xmlGenerator, "xmlGenerator must not be null");
        this.xmlEmbedder = Objects.requireNonNull(xmlEmbedder, "xmlEmbedder must not be null");
        this.eInvoiceValidator = Objects.requireNonNull(eInvoiceValidator, "eInvoiceValidator must not be null");
        this.archive = Objects.requireNonNull(archive, "archive must not be null");
        this.reader = Objects.requireNonNull(reader, "reader must not be null");
    }

    /**
     * Checks right after input whether the timesheet can be used: steps ⑤ and ⑥ on trial, with an empty
     * page instead of the invoice.
     *
     * @return invalid with the reasons, e.g. a password-protected file or CMYK colors
     */
    public ValidationResult checkTimesheet(Timesheet timesheet) throws IOException {
        Objects.requireNonNull(timesheet, "timesheet must not be null");
        byte[] merged;
        try {
            merged = pageAppender.append(emptyPage(), List.of(timesheet.pdf()));
        } catch (IOException e) {
            return ValidationResult.invalid("timesheet cannot be appended", List.of(e.getMessage()));
        }
        return pdfAValidator.validate(merged);
    }

    /**
     * Checks for double billing: reads all stored files for this customer and period (both file name templates,
     * no dry runs) and sorts out the invoices that were cancelled.
     *
     * @return the invoices that are not cancelled, those that are, and the files that could not be read
     * @throws IOException if the stored files cannot be listed
     */
    public ExistingInvoices findExisting(Customer customer, BillingPeriod period) throws IOException {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(period, "period must not be null");
        StoredFiles files = readAll(archive.find(customer, period));
        List<StoredFileContent> cancellations = files.read().stream().filter(file -> file.invoice().isCancellation())
                .toList();
        List<String> notCancelled = new ArrayList<>();
        List<CancelledInvoice> cancelled = new ArrayList<>();
        for (StoredFileContent file : files.read()) {
            if (file.invoice().isCancellation()) {
                continue;
            }
            Optional<StoredFileContent> cancellation = cancellationOf(file.invoice(), cancellations);
            if (cancellation.isPresent()) {
                cancelled.add(new CancelledInvoice(file.invoice().number(), cancellation.get().invoice().number()));
            } else {
                notCancelled.add(file.location());
            }
        }
        return new ExistingInvoices(notCancelled, cancelled, files.unreadable());
    }

    /**
     * Looks for a stored cancellation of this invoice: reads all stored files of its billing period, of any
     * customer (both file name templates, no dry runs), so that it is also found if the customer's name has
     * changed since.
     *
     * @return the cancellation, if there is one, and the files that could not be read
     * @throws IOException if the stored files cannot be listed
     */
    public CancellationSearch findCancellation(StoredInvoice original) throws IOException {
        Objects.requireNonNull(original, "original must not be null");
        StoredFiles files = readAll(archive.find(original.period()));
        return new CancellationSearch(cancellationOf(original, files.read()), files.unreadable());
    }

    private static Optional<StoredFileContent> cancellationOf(StoredInvoice invoice, List<StoredFileContent> files) {
        return files.stream()
                .filter(file -> file.invoice().isCancellation())
                .filter(file -> file.invoice().precedingInvoice() != null
                        && file.invoice().precedingInvoice().invoiceNumber().equals(invoice.number()))
                .findFirst();
    }

    private record StoredFiles(List<StoredFileContent> read, List<UnreadableFile> unreadable) {}

    /** Reads every file; a file that cannot be read is reported, not an error. */
    private StoredFiles readAll(List<String> locations) {
        List<StoredFileContent> read = new ArrayList<>();
        List<UnreadableFile> unreadable = new ArrayList<>();
        for (String location : locations) {
            try {
                read.add(new StoredFileContent(location, reader.read(archive.read(location).eInvoice())));
            } catch (IOException | RuntimeException e) {
                unreadable.add(new UnreadableFile(location, Objects.requireNonNullElse(e.getMessage(),
                        e.getClass().getSimpleName())));
            }
        }
        return new StoredFiles(read, unreadable);
    }

    /**
     * Loads the stored invoice with this number and reads its data from the embedded XML (dry runs are
     * ignored). The e-invoice is not validated again.
     *
     * @throws NoSuchInvoiceException if there is no such invoice
     * @throws IOException            if there is more than one, if it cannot be read or does not fit the invoices
     *                                of this tool, or if its XML has another number (a file that matches only by
     *                                its name); the message names the file
     */
    public StoredInvoice loadInvoice(String number) throws IOException {
        Objects.requireNonNull(number, "number must not be null");
        InvoiceArchive.StoredFile file = archive.load(number);
        StoredInvoice invoice;
        try {
            invoice = reader.read(file.eInvoice());
        } catch (IOException e) {
            throw new IOException("cannot read " + file.location() + ": " + e.getMessage(), e);
        }
        if (!invoice.number().equals(number)) {
            throw new IOException(file.location() + " contains invoice number " + invoice.number() + ", not "
                    + number);
        }
        return invoice;
    }

    /** Step ①: takes the next invoice number (without using it up) and calculates the invoice. */
    public Invoice prepare(InvoiceRequest request) throws IOException {
        return calculator.calculate(request, numbers.peekNext());
    }

    /**
     * Step ① for a cancellation: takes the next invoice number (without using it up, the same counter as for
     * invoices) and calculates the full cancellation of the original invoice.
     *
     * @param original         the invoice to cancel, e.g. from {@link #loadInvoice}
     * @param customer         the customer of the original, from the current configuration
     * @param cancellationDate the date of the cancellation, not before the date of the original
     * @param reason           why the invoice is cancelled, optional ({@code null} or blank for none)
     * @throws IllegalArgumentException if the original is itself a cancellation or the date is before it
     */
    public Invoice prepareCancellation(StoredInvoice original, Customer customer, LocalDate cancellationDate,
                                       String reason) throws IOException {
        Objects.requireNonNull(original, "original must not be null");
        return calculator.calculateCancellation(original, customer, cancellationDate, reason, numbers.peekNext());
    }

    /**
     * Steps ② to ⑪: creates, checks and stores the e-invoice (or cancellation) and uses up the invoice number.
     *
     * @param timesheets the timesheets to append; must be empty (or {@code null}) for a cancellation
     * @return where the e-invoice was stored
     * @throws InvoiceGenerationException with the failed step; nothing is stored if a step up to ⑨ fails
     * @throws IllegalArgumentException   for a cancellation with timesheets
     */
    public String generate(Invoice invoice, List<Timesheet> timesheets, ProgressListener progress)
            throws InvoiceGenerationException {
        ProgressListener listener = listener(progress);
        byte[] eInvoice = createEInvoice(invoice, timesheets, listener);
        String stored = run(Step.STORE_INVOICE, () -> archive.store(invoice, eInvoice), listener);
        try {
            numbers.markUsed(invoice.number());
        } catch (IOException e) {
            throw new InvoiceGenerationException(Step.INCREMENT_NUMBER, "the invoice was stored as " + stored
                    + ", but the invoice counter could not be updated: " + e.getMessage()
                    + ". Set it to the next number by hand.", e);
        }
        listener.completed(Step.INCREMENT_NUMBER);
        return stored;
    }

    /**
     * Dry run of {@link #generate}: steps ② to ⑩ with all checks, but ⑩ stores the e-invoice as a dry run
     * and ⑪ is skipped, so the invoice number stays unused.
     *
     * @return where the dry run was stored
     * @throws InvoiceGenerationException with the failed step; nothing is stored if a step up to ⑨ fails
     * @throws IllegalArgumentException   for a cancellation with timesheets
     */
    public String generateDryRun(Invoice invoice, List<Timesheet> timesheets, ProgressListener progress)
            throws InvoiceGenerationException {
        ProgressListener listener = listener(progress);
        byte[] eInvoice = createEInvoice(invoice, timesheets, listener);
        return run(Step.STORE_INVOICE, () -> archive.storeDryRun(invoice, eInvoice), listener);
    }

    private static ProgressListener listener(ProgressListener progress) {
        return progress == null ? step -> { } : progress;
    }

    /** Steps ② to ⑨ (without ⑤ for a cancellation), after checking that the number is still the next one. */
    private byte[] createEInvoice(Invoice invoice, List<Timesheet> timesheets, ProgressListener listener)
            throws InvoiceGenerationException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        List<Timesheet> attachments = timesheets == null ? List.of() : List.copyOf(timesheets);
        if (invoice.isCancellation() && !attachments.isEmpty()) {
            throw new IllegalArgumentException("a cancellation has no timesheets");
        }

        checkNumberIsStillNext(invoice);
        listener.completed(Step.CALCULATE_INVOICE);

        String xhtml = run(Step.FILL_TEMPLATE, () -> htmlRenderer.renderHtml(invoice, labels(attachments)), listener);
        byte[] invoicePdf = run(Step.RENDER_PDF, () -> pdfConverter.convert(xhtml), listener);
        check(Step.CHECK_TEXT, () -> checkText(invoice, invoicePdf), listener);
        byte[] merged = invoice.isCancellation() ? invoicePdf : run(Step.APPEND_TIMESHEETS,
                () -> pageAppender.append(invoicePdf, attachments.stream().map(Timesheet::pdf).toList()), listener);
        check(Step.CHECK_PDF_A, () -> pdfAValidator.validate(merged), listener);
        byte[] xml = run(Step.CREATE_XML, () -> xmlGenerator.generateXml(invoice, attachments), listener);
        byte[] eInvoice = run(Step.EMBED_XML, () -> xmlEmbedder.embed(merged, xml), listener);
        check(Step.VALIDATE_E_INVOICE, () -> eInvoiceValidator.validate(eInvoice), listener);
        return eInvoice;
    }

    /** Another invoice may have been created between {@link #prepare} and the confirmation. */
    private void checkNumberIsStillNext(Invoice invoice) throws InvoiceGenerationException {
        String next;
        try {
            next = numbers.peekNext();
        } catch (IOException e) {
            throw new InvoiceGenerationException(Step.CALCULATE_INVOICE, e.getMessage(), e);
        }
        if (!next.equals(invoice.number())) {
            throw new InvoiceGenerationException(Step.CALCULATE_INVOICE, "invoice number " + invoice.number()
                    + " is no longer the next number (now " + next + "); please start again", null);
        }
    }

    /** Step ④; for a cancellation, a failure hints at a template without a part for cancellations. */
    private ValidationResult checkText(Invoice invoice, byte[] pdf) throws IOException {
        ValidationResult result = textVerifier.verify(pdf, expectedTexts(invoice));
        if (result.valid() || !invoice.isCancellation()) {
            return result;
        }
        List<String> problems = new ArrayList<>(result.problems());
        problems.add("A cancellation must show the number of the cancelled invoice and the negative amounts. Does"
                + " the template have a part for cancellations (<#if invoice.cancellation>, see the built-in"
                + " template)?");
        return ValidationResult.invalid(result.summary(), problems);
    }

    /**
     * Texts that must be in the rendered PDF (step ④), formatted like in the template: the number and the gross
     * amount, for a cancellation also the number of the cancelled invoice (the gross amount is negative).
     */
    private List<String> expectedTexts(Invoice invoice) {
        return invoice.isCancellation()
                ? List.of(invoice.number(), invoice.precedingInvoice().invoiceNumber(), format.money(invoice.grossAmount()))
                : List.of(invoice.number(), format.money(invoice.grossAmount()));
    }

    private static List<String> labels(List<Timesheet> timesheets) {
        return timesheets.stream().map(Timesheet::label).toList();
    }

    private byte[] emptyPage() throws IOException {
        if (emptyPage == null) {
            emptyPage = pdfConverter.convert(EMPTY_PAGE);
        }
        return emptyPage;
    }

    @FunctionalInterface
    private interface Action<T> {
        T run() throws IOException;
    }

    private static <T> T run(Step step, Action<T> action, ProgressListener listener) throws InvoiceGenerationException {
        T result;
        try {
            result = action.run();
        } catch (IOException | RuntimeException e) {
            throw new InvoiceGenerationException(step, e.getMessage(), e);
        }
        listener.completed(step);
        return result;
    }

    private static void check(Step step, Action<ValidationResult> check, ProgressListener listener)
            throws InvoiceGenerationException {
        // Report the step only after the check has passed
        ValidationResult result = run(step, check, ignored -> { });
        if (!result.valid()) {
            throw new InvoiceGenerationException(step, result.summary(), result.problems(), null);
        }
        listener.completed(step);
    }
}
