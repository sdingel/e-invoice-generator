package de.steffendingel.einvoicegenerator.app;

import static de.steffendingel.einvoicegenerator.app.DialogSupport.row;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.Pdf;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.business.CancelledInvoice;
import de.steffendingel.einvoicegenerator.business.ConfiguredReferences;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceRequest;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.business.ReplacementNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The interactive dialog: asks for customer, invoice date, billing period, hours, timesheet and the
 * configured references, shows a summary and generates the invoice after confirmation. The texts are
 * English; dates, the billing period, hours and amounts are shown and read in the formats of the invoice
 * ({@code displayFormat} in {@code settings.yaml}).
 *
 * <p>Implausible values have to be confirmed, otherwise they are asked again: an invoice date other than today or
 * before the date of the stored invoice (or cancellation) with the previous number, a billing period that ends after the invoice date or starts long before it, and more than
 * {@link #MAX_PLAUSIBLE_HOURS} hours.
 *
 * <p>Before the hours are asked, it looks at the stored invoices for the same customer and month: a cancelled invoice
 * that was already replaced is only a note; an invoice that was not cancelled, or a stored file that cannot be read,
 * is warned about and has to be confirmed (double billing). Then, if there are cancelled invoices that were not
 * replaced yet, it asks whether the new invoice replaces one of them, without a default, as the choice ends up
 * permanently in the invoice. A replacement refers to the cancelled invoice and its cancellation (see
 * {@link ReplacementNote}); its invoice date must not be before the cancellation, otherwise the invoice date is
 * asked again.
 *
 * <p>In a dry run the dialog is the same, with the same checks; it says that it is a dry run and creates the
 * invoice as a dry run, with the prefix of a dry run before its number (e.g. "ENTWURF-304", see
 * {@link InvoiceService#dryRunPrefix}).
 *
 * <p>{@link CancellationDialog} cancels an invoice; it shares the questions and outputs of {@link DialogSupport}.
 */
public final class InteractiveDialog {

    /** At most two decimals for the hours (quarter hours are enough), fewer if the hours format shows fewer. */
    private static final int MAX_HOURS_DECIMALS = 2;
    /** Example month for the input hint, shown in the configured format. */
    private static final LocalDate EXAMPLE_MONTH = LocalDate.of(2026, 10, 1);
    /**
     * A billing period that starts more than this many days before the invoice date is probably the wrong month:
     * invoices are normally created at the start of the following month.
     */
    private static final int MAX_DAYS_SINCE_PERIOD_START = 50;
    /** More hours than this in one billing period are probably a typo (e.g. 375 instead of 37,5). */
    private static final BigDecimal MAX_PLAUSIBLE_HOURS = new BigDecimal("200");
    private static final String INVOICE = "invoice";
    /** Answer that leaves a configured reference off the invoice. */
    private static final String NO_REFERENCE = "-";

    private final InvoiceService service;
    private final List<Customer> customers;
    private final Console console;
    private final LocalDate today;
    private final Path workingDirectory;
    private final Path homeDirectory;
    private final DisplayFormat format;
    /** Digits with the configured decimal separator; no sign, exponent or grouping separator. */
    private final Pattern hoursInput;
    private final int hoursDecimals;
    private final boolean dryRun;
    private final DialogSupport support;

    /**
     * @param workingDirectory relative paths of the timesheet refer to this directory
     * @param homeDirectory    "~" in paths refers to this directory
     * @param format           formats of the invoice, also for the input and the summary
     * @param dryRun           whether to create the invoice as a dry run (see {@link InvoiceService#generateDryRun})
     */
    public InteractiveDialog(InvoiceService service, List<Customer> customers, Console console, LocalDate today,
                             Path workingDirectory, Path homeDirectory, DisplayFormat format, boolean dryRun) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.customers = List.copyOf(customers);
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.today = Objects.requireNonNull(today, "today must not be null");
        this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory must not be null");
        this.homeDirectory = Objects.requireNonNull(homeDirectory, "homeDirectory must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.dryRun = dryRun;
        this.support = new DialogSupport(console, format);
        this.hoursDecimals = Math.min(MAX_HOURS_DECIMALS, format.hoursDecimals());
        this.hoursInput = Pattern.compile("[0-9]+" + (hoursDecimals == 0 ? ""
                : "(" + Pattern.quote(String.valueOf(format.decimalSeparator())) + "[0-9]{1," + hoursDecimals + "})?"));
        if (this.customers.isEmpty()) {
            throw new IllegalArgumentException("customers must not be empty");
        }
    }

    /** Runs the dialog. */
    public Outcome run() {
        return support.run(this::dialog, INVOICE);
    }

    private Outcome dialog() throws IOException {
        if (dryRun) {
            support.printDryRun(service, INVOICE);
        }
        Customer customer = askCustomer();
        Optional<Invoice> previous = support.previousInvoice(service);
        LocalDate askedDate = askInvoiceDate(previous);
        BillingPeriod period = askPeriod(askedDate);

        InvoiceService.ExistingInvoices existing = service.findExisting(customer, period);
        if (!checkDoubleBilling(customer, period, existing)) {
            return support.abort(INVOICE);
        }
        Replacement replacement = askReplaced(existing.cancelled(), askedDate, previous);

        BigDecimal hours = askHours();
        TimesheetFile timesheet = askTimesheet();
        References references = askReferences(customer.references());
        InvoiceRequest request = new InvoiceRequest(customer, period, hours, replacement.invoiceDate(), references,
                timesheet.fileName(), timesheet.content(), replacement.replaced());
        Optional<PreparedInvoice> preparation = support.prepare(() -> service.prepare(request, dryRun), INVOICE);
        if (preparation.isEmpty()) {
            return Outcome.FAILED;
        }
        PreparedInvoice prepared = preparation.get();

        printSummary(prepared.invoice(), replacement.replaced());
        if (!support.askYesNo(dryRun ? "Create the invoice (dry run)?" : "Create the invoice?", true)) {
            return support.abort(INVOICE);
        }
        return support.generate(service, prepared, dryRun, INVOICE);
    }

    private Customer askCustomer() {
        console.println("Customer:");
        return support.askCustomer(customers);
    }

    /**
     * Warns about invoices for this customer and month that were not cancelled and about files that cannot be
     * read (each could be such an invoice), and asks whether to continue; cancelled invoices that were already
     * replaced are only a note. Cancelled invoices that were not replaced yet are offered by {@link #askReplaced}.
     *
     * @return whether to continue
     */
    private boolean checkDoubleBilling(Customer customer, BillingPeriod period,
                                       InvoiceService.ExistingInvoices existing) {
        String month = format.month(period.from());
        existing.replaced().forEach(replaced -> console.println("ℹ Invoice "
                + replaced.cancelled().invoice().invoiceNumber() + " for " + month + " was cancelled by "
                + replaced.cancelled().cancellation().invoiceNumber() + " and replaced by "
                + replaced.replacementNumber() + "."));
        List<String> notCancelled = existing.notCancelled();
        if (!notCancelled.isEmpty()) {
            console.println("⚠ There " + (notCancelled.size() == 1 ? "is already an invoice" : "are already invoices")
                    + " for " + customer.shortName() + " for " + month + ":");
            notCancelled.forEach(file -> console.println("  " + file));
        }
        support.printUnreadable(existing.unreadable());
        return notCancelled.isEmpty() && existing.unreadable().isEmpty() || support.askYesNo("Continue anyway?", false);
    }

    /** The invoice date and the cancelled invoice that the invoice replaces ({@code null} for none). */
    private record Replacement(LocalDate invoiceDate, CancelledInvoice replaced) {}

    /**
     * Asks whether the invoice replaces one of the cancelled invoices that were not replaced yet; nothing is asked if
     * there is none. There is no default. If the invoice date is before the chosen cancellation, the invoice date
     * and then the question are asked again.
     *
     * @param cancelled   the cancelled invoices of the customer and month that were not replaced yet
     * @param invoiceDate the invoice date asked so far
     * @param previous    the invoice or cancellation with the previous number, for asking the date again
     */
    private Replacement askReplaced(List<CancelledInvoice> cancelled, LocalDate invoiceDate,
                                    Optional<Invoice> previous) {
        if (cancelled.isEmpty()) {
            return new Replacement(invoiceDate, null);
        }
        LocalDate date = invoiceDate;
        while (true) {
            Optional<CancelledInvoice> choice = askReplacedInvoice(cancelled);
            if (choice.isEmpty()) {
                return new Replacement(date, null);
            }
            PrecedingInvoice cancellation = choice.get().cancellation();
            if (!date.isBefore(cancellation.invoiceDate())) {
                return new Replacement(date, choice.get());
            }
            console.println("✘ The invoice date " + format.date(date) + " is before cancellation "
                    + cancellation.invoiceNumber() + " of " + format.date(cancellation.invoiceDate()) + ".");
            date = askInvoiceDate(previous);
        }
    }

    /** Lists the cancelled invoices and asks for one by its number in the list; the last entry is none. */
    private Optional<CancelledInvoice> askReplacedInvoice(List<CancelledInvoice> cancelled) {
        console.println("Does this invoice replace a cancelled invoice?");
        for (int i = 0; i < cancelled.size(); i++) {
            console.println("  " + (i + 1) + ") " + describe(cancelled.get(i)));
        }
        int none = cancelled.size() + 1;
        console.println("  " + none + ") No, a new independent invoice");
        while (true) {
            String answer = console.readLine("Choice: ").trim();
            for (int i = 1; i <= none; i++) {
                if (answer.equals(String.valueOf(i))) {
                    return i == none ? Optional.empty() : Optional.of(cancelled.get(i - 1));
                }
            }
            console.println("  Please enter a number from 1 to " + none + ".");
        }
    }

    /** E.g. "301 of 03.11.2026, cancelled by 303 of 10.11.2026". */
    private String describe(CancelledInvoice cancelled) {
        return cancelled.invoice().invoiceNumber() + " of " + format.date(cancelled.invoice().invoiceDate())
                + ", cancelled by " + cancelled.cancellation().invoiceNumber() + " of "
                + format.date(cancelled.cancellation().invoiceDate());
    }

    /**
     * Asks for the invoice date; a date other than today or before the date of the invoice with the previous number
     * has to be confirmed, otherwise it is asked again.
     *
     * @param previous the invoice or cancellation with the previous number, if it was found
     */
    private LocalDate askInvoiceDate(Optional<Invoice> previous) {
        while (true) {
            LocalDate invoiceDate = support.askDate("Invoice date", today);
            List<String> warnings = new ArrayList<>();
            if (!invoiceDate.equals(today)) {
                warnings.add("The invoice date " + format.date(invoiceDate) + " is not today (" + format.date(today)
                        + ").");
            }
            support.orderWarning(INVOICE, invoiceDate, previous).ifPresent(warnings::add);
            if (support.confirmWarnings(warnings)) {
                return invoiceDate;
            }
        }
    }

    /**
     * Asks for the billing period (default: the month before the invoice date); an implausible period has to be
     * confirmed, otherwise it is asked again.
     */
    private BillingPeriod askPeriod(LocalDate invoiceDate) {
        while (true) {
            BillingPeriod period = askMonth(InvoiceFactory.defaultPeriod(invoiceDate));
            Optional<String> warning = periodWarning(period, invoiceDate);
            if (warning.isEmpty() || support.confirmWarning(warning.get())) {
                return period;
            }
        }
    }

    /**
     * A warning if the period ends after the invoice date (the service is not complete yet) or starts more than
     * {@value #MAX_DAYS_SINCE_PERIOD_START} days before it (probably the wrong month).
     */
    private Optional<String> periodWarning(BillingPeriod period, LocalDate invoiceDate) {
        if (period.to().isAfter(invoiceDate)) {
            return Optional.of("The billing period " + format.month(period.from()) + " ends after the invoice date "
                    + format.date(invoiceDate) + ", so the service is not complete yet.");
        }
        if (ChronoUnit.DAYS.between(period.from(), invoiceDate) > MAX_DAYS_SINCE_PERIOD_START) {
            return Optional.of("The billing period " + format.month(period.from()) + " starts more than "
                    + MAX_DAYS_SINCE_PERIOD_START + " days before the invoice date " + format.date(invoiceDate) + ".");
        }
        return Optional.empty();
    }

    private BillingPeriod askMonth(BillingPeriod defaultValue) {
        String defaultMonth = format.month(defaultValue.from());
        while (true) {
            String answer = console.readLine("Billing period [" + defaultMonth + "]: ").trim();
            if (answer.isEmpty()) {
                return defaultValue;
            }
            try {
                return BillingPeriod.of(format.parseMonth(answer));
            } catch (DateTimeParseException e) {
                console.println("  Please enter a month like " + format.month(EXAMPLE_MONTH) + " (October 2026).");
            }
        }
    }

    /**
     * Asks for the hours; more than {@link #MAX_PLAUSIBLE_HOURS} have to be confirmed, otherwise they are asked
     * again.
     */
    private BigDecimal askHours() {
        while (true) {
            BigDecimal hours = askPositiveHours();
            if (hours.compareTo(MAX_PLAUSIBLE_HOURS) <= 0
                    || support.confirmWarning(format.hours(hours) + " hours are more than "
                    + format.hours(MAX_PLAUSIBLE_HOURS) + " hours in one billing period.")) {
                return hours;
            }
        }
    }

    private BigDecimal askPositiveHours() {
        while (true) {
            String answer = console.readLine("Hours: ").trim();
            if (hoursInput.matcher(answer).matches()) {
                BigDecimal hours = new BigDecimal(answer.replace(format.decimalSeparator(), '.'));
                if (hours.signum() > 0) {
                    return hours;
                }
            }
            console.println(hoursDecimals == 0
                    ? "  Please enter a positive whole number, e.g. 37."
                    : "  Please enter a positive number with at most " + (hoursDecimals == 1 ? "one decimal" : "two decimals")
                    + ", e.g. 37" + format.decimalSeparator() + "5 (no grouping separators).");
        }
    }

    /**
     * Asks for the timesheet until a readable PDF file is given. Whether its pages can be appended (e.g. not
     * password-protected, PDF/A-compatible) is checked when the invoice is created.
     */
    private TimesheetFile askTimesheet() {
        while (true) {
            String answer = console.readPath("Timesheet (PDF): ").trim();
            Optional<Path> file = resolve(answer);
            Optional<byte[]> content = file.flatMap(this::read);
            if (content.isEmpty()) {
                continue;
            }
            if (!Pdf.isPdf(content.get())) {
                console.println("  Not a PDF file: " + file.get());
                continue;
            }
            return new TimesheetFile(file.get().getFileName().toString(), content.get());
        }
    }

    /** The timesheet as read in the dialog. */
    private record TimesheetFile(String fileName, byte[] content) {}

    /**
     * Asks every configured reference: a configured value is the default ("-" leaves it out),
     * {@link ConfiguredReferences#ASK} is asked without a default. References that are not configured are not asked.
     */
    private References askReferences(ConfiguredReferences configured) {
        if (configured.equals(ConfiguredReferences.NONE)) {
            return References.NONE;
        }
        console.println("References (Enter keeps the value in brackets, " + NO_REFERENCE + " leaves the reference out):");
        return new References(
                askReference("Contract", configured.contract()),
                askReference("Order number", configured.orderNumber()),
                askReference("Buyer reference", configured.buyerReference()),
                askReference("Supplier number", configured.supplierNumber()));
    }

    /** Returns the value for the invoice, {@code null} for none. */
    private String askReference(String label, String configured) {
        if (configured == null) {
            return null;
        }
        boolean ask = configured.equals(ConfiguredReferences.ASK);
        while (true) {
            String answer = console.readLine(ask ? label + ": " : label + " [" + configured + "]: ").trim();
            if (answer.isEmpty()) {
                return ask ? null : configured;
            }
            if (answer.equals(NO_REFERENCE)) {
                return null;
            }
            if (!answer.equals(ConfiguredReferences.ASK)) {
                return answer;
            }
            console.println("  Please enter the reference, or " + NO_REFERENCE + " to leave it out.");
        }
    }

    /** Resolves "~" (see {@link HomePaths}) and relative paths; prints a message and returns empty if there is no such file. */
    private Optional<Path> resolve(String input) {
        if (input.isEmpty()) {
            console.println("  Please enter the path to the PDF file.");
            return Optional.empty();
        }
        String unquoted = input.length() > 1 && input.startsWith("\"") && input.endsWith("\"")
                ? input.substring(1, input.length() - 1) : input;
        Path path;
        try {
            path = HomePaths.resolve(unquoted, homeDirectory, workingDirectory);
        } catch (InvalidPathException e) {
            console.println("  Invalid path: " + input);
            return Optional.empty();
        }
        if (!Files.isRegularFile(path)) {
            console.println("  File not found: " + path);
            return Optional.empty();
        }
        return Optional.of(path.normalize());
    }

    /** Reads the file; prints a message and returns empty if it cannot be read or is empty. */
    private Optional<byte[]> read(Path file) {
        byte[] content;
        try {
            content = Files.readAllBytes(file);
        } catch (IOException e) {
            console.println("  Cannot read file: " + file + " (" + reason(e) + ")");
            return Optional.empty();
        }
        if (content.length == 0) {
            console.println("  File is empty: " + file);
            return Optional.empty();
        }
        return Optional.of(content);
    }

    /** The message of a {@link FileSystemException} also contains the path, so only its reason is used. */
    private static String reason(IOException e) {
        if (e instanceof AccessDeniedException) {
            return "access denied";
        }
        if (e instanceof FileSystemException fileSystemException) {
            return Objects.requireNonNullElse(fileSystemException.getReason(), e.getClass().getSimpleName());
        }
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }

    private void printSummary(Invoice invoice, CancelledInvoice replaced) {
        console.println(DialogSupport.LINE);
        console.println("Invoice no. " + invoice.invoiceNumber() + " to " + invoice.buyer().name());
        console.println(row("Invoice date", format.date(invoice.invoiceDate())));
        support.printAmounts(invoice);
        console.println(row("Due date", format.date(invoice.dueDate())));
        console.println(row("Payment note", invoice.paymentTerms()));
        support.printIfPresent("Payment reference", invoice.paymentReference());
        if (replaced != null) {
            console.println(row("Replaces", replaced.invoice().invoiceNumber() + " of "
                    + format.date(replaced.invoice().invoiceDate()) + " (cancelled by "
                    + replaced.cancellation().invoiceNumber() + " of "
                    + format.date(replaced.cancellation().invoiceDate()) + ")"));
            console.println(row("Note", invoice.note()));
        }
        support.printReferences(invoice.references());
        for (Attachment attachment : invoice.attachments()) {
            console.println(row("Attachment", attachment.description() + " (" + attachment.fileName() + ")"));
        }
        console.println(DialogSupport.LINE);
    }
}
