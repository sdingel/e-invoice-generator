package de.steffendingel.einvoicegenerator.cli;

import de.steffendingel.einvoicegenerator.InvoiceGenerationException;
import de.steffendingel.einvoicegenerator.InvoiceService;
import de.steffendingel.einvoicegenerator.Step;
import de.steffendingel.einvoicegenerator.config.HomePaths;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.model.ValidationResult;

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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The interactive dialog: asks for customer, invoice date, billing period, hours, timesheet and the
 * configured references, shows a summary and generates the invoice after confirmation. The texts are
 * English; dates, the billing period, hours and amounts are shown and read in the formats of the invoice
 * ({@code invoiceFormat} in {@code settings.yaml}).
 *
 * <p>Before the hours are asked, it warns about double billing: an invoice for the same customer and month that
 * was not cancelled, or a stored file that cannot be read, has to be confirmed; a cancelled invoice is only a
 * note.
 *
 * <p>In a dry run the dialog is the same; it says that it is a dry run, does not warn about an existing
 * invoice for the customer and period, and creates the invoice as a dry run.
 *
 * <p>{@link CancellationDialog} cancels an invoice; it shares the questions and outputs of {@link DialogSupport}.
 */
public final class InteractiveDialog {

    /** How the dialog (or the {@link CancellationDialog}) ended; {@code App} maps it to the exit code. */
    public enum Outcome {
        /** The invoice or cancellation (or the dry run) was created. */
        CREATED,
        /** An error; the messages have been shown. */
        FAILED,
        /** Aborted by the user; nothing was created. */
        ABORTED
    }

    /** At most two decimals for the hours (quarter hours are enough), fewer if the hours format shows fewer. */
    private static final int MAX_HOURS_DECIMALS = 2;
    /** Example month for the input hint, shown in the configured format. */
    private static final LocalDate EXAMPLE_MONTH = LocalDate.of(2026, 10, 1);
    /**
     * A billing period that starts more than this many days before the invoice date is probably the wrong month:
     * invoices are normally created at the start of the following month.
     */
    private static final int MAX_DAYS_SINCE_PERIOD_START = 50;
    /** Answer that leaves a configured reference off the invoice. */
    private static final String NO_REFERENCE = "-";

    private final InvoiceService service;
    private final List<Customer> customers;
    private final Console console;
    private final LocalDate today;
    private final Path workingDirectory;
    private final Path homeDirectory;
    private final InvoiceFormat format;
    private final TimesheetLabel timesheetLabel;
    /** Digits with the configured decimal separator; no sign, exponent or grouping separator. */
    private final Pattern hoursInput;
    private final int hoursDecimals;
    private final boolean dryRun;
    private final DialogSupport support;

    /**
     * @param workingDirectory relative paths of the timesheet refer to this directory
     * @param homeDirectory    "~" in paths refers to this directory
     * @param format           formats of the invoice, also for the input and the summary
     * @param timesheetLabel   label of the timesheet on the invoice and in the XML
     * @param dryRun           whether to create the invoice as a dry run (see {@link InvoiceService#generateDryRun})
     */
    public InteractiveDialog(InvoiceService service, List<Customer> customers, Console console, LocalDate today,
                             Path workingDirectory, Path homeDirectory, InvoiceFormat format,
                             TimesheetLabel timesheetLabel, boolean dryRun) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.customers = List.copyOf(customers);
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.today = Objects.requireNonNull(today, "today must not be null");
        this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory must not be null");
        this.homeDirectory = Objects.requireNonNull(homeDirectory, "homeDirectory must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.timesheetLabel = Objects.requireNonNull(timesheetLabel, "timesheetLabel must not be null");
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
        try {
            return dialog();
        } catch (DialogAbortedException e) {
            console.println();
            console.println("Aborted, no invoice was created.");
            return Outcome.ABORTED;
        } catch (IOException e) {
            console.println("✘ Error: " + e.getMessage());
            return Outcome.FAILED;
        }
    }

    private Outcome dialog() throws IOException {
        if (dryRun) {
            console.println("Dry run: the invoice is stored with the suffix -dry-run, the invoice counter is not"
                    + " changed.");
        }
        Customer customer = askCustomer();
        LocalDate invoiceDate = askInvoiceDate();
        BillingPeriod period = askPeriod(invoiceDate);

        // A dry run may be repeated after the real invoice, e.g. to test a template change
        if (!dryRun && !checkDoubleBilling(customer, period)) {
            return abort();
        }

        BigDecimal hours = askHours();
        Timesheet timesheet = askTimesheet(period);
        References references = askReferences(customer.references());
        Invoice invoice = service.prepare(new InvoiceRequest(customer, period, hours, invoiceDate, references));

        printSummary(invoice, timesheet);
        if (!support.askYesNo(dryRun ? "Create the invoice (dry run)?" : "Create the invoice?", true)) {
            return abort();
        }
        return generate(invoice, timesheet);
    }

    private Customer askCustomer() {
        console.println("Customer:");
        return support.askCustomer(customers, true);
    }

    /**
     * Warns about invoices for this customer and month that were not cancelled and about files that cannot be
     * read (each could be such an invoice), and asks whether to continue; cancelled invoices are only a note.
     *
     * @return whether to continue
     */
    private boolean checkDoubleBilling(Customer customer, BillingPeriod period) throws IOException {
        InvoiceService.ExistingInvoices existing = service.findExisting(customer, period);
        String month = format.month(period.from());
        existing.cancelled().forEach(cancelled -> console.println("ℹ Invoice " + cancelled.number() + " for " + month
                + " was cancelled by " + cancelled.cancellationNumber() + "."));
        List<String> notCancelled = existing.notCancelled();
        if (!notCancelled.isEmpty()) {
            console.println("⚠ There " + (notCancelled.size() == 1 ? "is already an invoice" : "are already invoices")
                    + " for " + customer.shortName() + " for " + month + ":");
            notCancelled.forEach(file -> console.println("  " + file));
        }
        support.printUnreadable(existing.unreadable());
        return notCancelled.isEmpty() && existing.unreadable().isEmpty() || support.askYesNo("Continue anyway?", false);
    }

    /** Asks for the invoice date; a date other than today has to be confirmed, otherwise it is asked again. */
    private LocalDate askInvoiceDate() {
        while (true) {
            LocalDate invoiceDate = support.askDate("Invoice date", today);
            if (invoiceDate.equals(today)
                    || support.confirmWarning("The invoice date " + format.date(invoiceDate) + " is not today ("
                    + format.date(today) + ").")) {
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
            BillingPeriod period = askMonth(BillingPeriod.previousMonthOf(invoiceDate));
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

    private BigDecimal askHours() {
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

    private Timesheet askTimesheet(BillingPeriod period) throws IOException {
        String label = timesheetLabel.format(period.from(), format);
        while (true) {
            String answer = console.readPath("Timesheet (PDF): ").trim();
            Optional<Path> file = resolve(answer);
            Optional<byte[]> content = file.flatMap(this::read);
            if (content.isEmpty()) {
                continue;
            }
            Timesheet timesheet = new Timesheet(file.get().getFileName().toString(), label, content.get());
            ValidationResult check = service.checkTimesheet(timesheet);
            if (check.valid()) {
                console.println("✔ Timesheet is suitable");
                return timesheet;
            }
            console.println("✘ The timesheet cannot be used: " + check.summary());
            check.problems().forEach(problem -> console.println("  - " + problem));
            console.println("  Please choose another file (e.g. exported as PDF/A).");
        }
    }

    /**
     * Asks every configured reference: a configured value is the default ("-" leaves it out),
     * {@link References#ASK} is asked without a default. References that are not configured are not asked.
     */
    private References askReferences(References configured) {
        if (configured.equals(References.NONE)) {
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
        boolean ask = configured.equals(References.ASK);
        while (true) {
            String answer = console.readLine(ask ? label + ": " : label + " [" + configured + "]: ").trim();
            if (answer.isEmpty()) {
                return ask ? null : configured;
            }
            if (answer.equals(NO_REFERENCE)) {
                return null;
            }
            if (!answer.equals(References.ASK)) {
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

    private void printSummary(Invoice invoice, Timesheet timesheet) {
        console.println(DialogSupport.LINE);
        console.println("Invoice no. " + invoice.number() + " to " + invoice.customer().name());
        console.println(row("Invoice date", format.date(invoice.invoiceDate())));
        console.println(row("Billing period", format.date(invoice.period().from()) + " – "
                + format.date(invoice.period().to())));
        console.println(row(format.hours(invoice.hours()) + " h × " + format.money(invoice.hourlyRate()),
                support.amount(invoice.netAmount())));
        console.println(row("plus " + format.vatRate(invoice.vatRate()) + " VAT", support.amount(invoice.vatAmount())));
        console.println(row("Total", support.amount(invoice.grossAmount())));
        console.println(row("Due date", format.date(invoice.dueDate())));
        console.println(row("Payment note", invoice.paymentNote()));
        support.printReferences(invoice.references());
        console.println(row("Attachment", timesheet.label() + " (" + timesheet.fileName() + ")"));
        console.println(DialogSupport.LINE);
    }

    private static String row(String label, String value) {
        return DialogSupport.row(label, value);
    }

    private Outcome generate(Invoice invoice, Timesheet timesheet) {
        InvoiceService.ProgressListener progress = support.progress("Invoice");
        try {
            if (dryRun) {
                String stored = service.generateDryRun(invoice, List.of(timesheet), progress);
                console.println("– " + Step.INCREMENT_NUMBER.number() + " Invoice number not incremented (dry run)");
                console.println();
                console.println("Dry run created: " + stored);
                console.println("The invoice counter was not changed; the next invoice gets number " + invoice.number()
                        + " again.");
                return Outcome.CREATED;
            }
            String stored = service.generate(invoice, List.of(timesheet), progress);
            console.println();
            console.println("Invoice created: " + stored);
            return Outcome.CREATED;
        } catch (InvoiceGenerationException e) {
            support.printFailure(e, "invoice");
            return Outcome.FAILED;
        }
    }

    private Outcome abort() {
        console.println("Aborted, no invoice was created.");
        return Outcome.ABORTED;
    }
}
