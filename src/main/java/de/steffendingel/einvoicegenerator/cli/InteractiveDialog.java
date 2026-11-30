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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The interactive dialog: asks for customer, invoice date, billing period, hours, timesheet and the
 * configured references, shows a summary and generates the invoice after confirmation. The texts are
 * English; dates, the billing period, hours and amounts are shown and read in the formats of the invoice
 * ({@code invoiceFormat} in {@code settings.yaml}).
 *
 * <p>In a dry run the dialog is the same; it says that it is a dry run, does not warn about an existing
 * invoice for the customer and period, and creates the invoice as a dry run.
 */
public final class InteractiveDialog {

    /** How the dialog ended; {@code App} maps it to the exit code. */
    public enum Outcome {
        /** The invoice (or the dry run) was created. */
        CREATED,
        /** An error; the messages have been shown. */
        FAILED,
        /** Aborted by the user; no invoice was created. */
        ABORTED
    }

    private static final String LINE = "─".repeat(52);
    /** At most two decimals for the hours (quarter hours are enough), fewer if the hours format shows fewer. */
    private static final int MAX_HOURS_DECIMALS = 2;
    /** Example values for the input hints, shown in the configured formats. */
    private static final LocalDate EXAMPLE_DATE = LocalDate.of(2026, 11, 9);
    private static final LocalDate EXAMPLE_MONTH = LocalDate.of(2026, 10, 1);
    /**
     * A billing period that starts more than this many days before the invoice date is probably the wrong month:
     * invoices are normally created at the start of the following month.
     */
    private static final int MAX_DAYS_SINCE_PERIOD_START = 50;
    /** Answer that leaves a configured reference off the invoice. */
    private static final String NO_REFERENCE = "-";

    private static final Map<Step, String> STEP_TEXTS = Map.ofEntries(
            Map.entry(Step.CALCULATE_INVOICE, "Invoice number checked"),
            Map.entry(Step.FILL_TEMPLATE, "Template filled"),
            Map.entry(Step.RENDER_PDF, "PDF created"),
            Map.entry(Step.CHECK_TEXT, "Text in the PDF checked"),
            Map.entry(Step.APPEND_TIMESHEETS, "Timesheet appended"),
            Map.entry(Step.CHECK_PDF_A, "PDF/A-3b checked"),
            Map.entry(Step.CREATE_XML, "XML created"),
            Map.entry(Step.EMBED_XML, "XML embedded"),
            Map.entry(Step.VALIDATE_E_INVOICE, "E-invoice validated"),
            Map.entry(Step.STORE_INVOICE, "Invoice stored"),
            Map.entry(Step.INCREMENT_NUMBER, "Invoice number incremented"));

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
        Optional<String> existing = dryRun ? Optional.empty() : service.findExisting(customer, period);
        if (existing.isPresent()) {
            console.println("⚠ There is already an invoice for " + customer.shortName() + " for "
                    + format.month(period.from()) + ":");
            console.println("  " + existing.get());
            if (!askYesNo("Continue anyway?", false)) {
                return abort();
            }
        }

        BigDecimal hours = askHours();
        Timesheet timesheet = askTimesheet(period);
        References references = askReferences(customer.references());
        Invoice invoice = service.prepare(new InvoiceRequest(customer, period, hours, invoiceDate, references));

        printSummary(invoice, timesheet);
        if (!askYesNo(dryRun ? "Create the invoice (dry run)?" : "Create the invoice?", true)) {
            return abort();
        }
        return generate(invoice, timesheet);
    }

    private Customer askCustomer() {
        console.println("Customer:");
        for (int i = 0; i < customers.size(); i++) {
            Customer customer = customers.get(i);
            console.println(String.format(Locale.ROOT, "  %d) %-12s %s", i + 1, customer.id(), customer.name()));
        }
        while (true) {
            String answer = console.readLine("Choice [1]: ").trim();
            if (answer.isEmpty()) {
                return customers.get(0);
            }
            for (int i = 0; i < customers.size(); i++) {
                if (answer.equals(String.valueOf(i + 1)) || answer.equalsIgnoreCase(customers.get(i).id())) {
                    return customers.get(i);
                }
            }
            console.println("  Please enter a number from 1 to " + customers.size() + " or a customer ID.");
        }
    }

    /** Asks for the invoice date; a date other than today has to be confirmed, otherwise it is asked again. */
    private LocalDate askInvoiceDate() {
        while (true) {
            LocalDate invoiceDate = askDate("Invoice date", today);
            if (invoiceDate.equals(today)
                    || confirmWarning("The invoice date " + format.date(invoiceDate) + " is not today ("
                    + format.date(today) + ").")) {
                return invoiceDate;
            }
        }
    }

    private LocalDate askDate(String label, LocalDate defaultValue) {
        while (true) {
            String answer = console.readLine(label + " [" + format.date(defaultValue) + "]: ").trim();
            if (answer.isEmpty()) {
                return defaultValue;
            }
            try {
                return format.parseDate(answer);
            } catch (DateTimeParseException e) {
                console.println("  Please enter a date like " + format.date(EXAMPLE_DATE) + " (9 November 2026).");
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
            if (warning.isEmpty() || confirmWarning(warning.get())) {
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

    /** Shows the warning and asks whether to continue; the default is no. */
    private boolean confirmWarning(String warning) {
        console.println("⚠ " + warning);
        return askYesNo("Continue anyway?", false);
    }

    private boolean askYesNo(String question, boolean defaultValue) {
        while (true) {
            String answer = console.readLine(question + (defaultValue ? " [Y/n]: " : " [y/N]: ")).trim().toLowerCase(Locale.ROOT);
            if (answer.isEmpty()) {
                return defaultValue;
            }
            if (answer.equals("y") || answer.equals("yes")) {
                return true;
            }
            if (answer.equals("n") || answer.equals("no")) {
                return false;
            }
            console.println("  Please enter y or n.");
        }
    }

    private void printSummary(Invoice invoice, Timesheet timesheet) {
        console.println(LINE);
        console.println("Invoice no. " + invoice.number() + " to " + invoice.customer().name());
        console.println(row("Invoice date", format.date(invoice.invoiceDate())));
        console.println(row("Billing period", format.date(invoice.period().from()) + " – "
                + format.date(invoice.period().to())));
        console.println(row(format.hours(invoice.hours()) + " h × " + format.money(invoice.hourlyRate()),
                amount(invoice.netAmount())));
        console.println(row("plus " + format.vatRate(invoice.vatRate()) + " VAT", amount(invoice.vatAmount())));
        console.println(row("Total", amount(invoice.grossAmount())));
        console.println(row("Due date", format.date(invoice.dueDate())));
        console.println(row("Payment note", invoice.paymentNote()));
        References references = invoice.references();
        printIfPresent("Contract", references.contract());
        printIfPresent("Order number", references.orderNumber());
        printIfPresent("Buyer reference", references.buyerReference());
        printIfPresent("Supplier number", references.supplierNumber());
        console.println(row("Attachment", timesheet.label() + " (" + timesheet.fileName() + ")"));
        console.println(LINE);
    }

    private void printIfPresent(String label, String value) {
        if (value != null) {
            console.println(row(label, value));
        }
    }

    private static String row(String label, String value) {
        return String.format(Locale.ROOT, "%-24s %s", label, value);
    }

    /** "=   676,88 €", right-aligned so that the amounts line up. */
    private String amount(BigDecimal value) {
        return String.format(Locale.ROOT, "= %13s", format.money(value));
    }

    private Outcome generate(Invoice invoice, Timesheet timesheet) {
        InvoiceService.ProgressListener progress = step -> console.println("✔ " + step.number() + " " + STEP_TEXTS.get(step));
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
            console.println("✘ Error in step " + e.getMessage());
            e.problems().forEach(problem -> console.println("  - " + problem));
            console.println(e.step() == Step.INCREMENT_NUMBER
                    ? "The invoice was stored, but the invoice counter was not incremented (see above)."
                    : "No invoice was stored; the invoice number is still free.");
            return Outcome.FAILED;
        }
    }

    private Outcome abort() {
        console.println("Aborted, no invoice was created.");
        return Outcome.ABORTED;
    }
}
