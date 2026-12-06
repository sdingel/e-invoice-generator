package de.steffendingel.einvoicegenerator.cli;

import de.steffendingel.einvoicegenerator.InvoiceGenerationException;
import de.steffendingel.einvoicegenerator.InvoiceService;
import de.steffendingel.einvoicegenerator.Step;
import de.steffendingel.einvoicegenerator.archive.NoSuchInvoiceException;
import de.steffendingel.einvoicegenerator.cli.InteractiveDialog.Outcome;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The dialog of {@code e-invoice-generator cancel}: cancels a stored invoice completely. Asks for the number of
 * the invoice (unless it was given on the command line), shows the original, finds its customer in the current
 * configuration, asks for the cancellation date and an optional reason, shows a summary and creates the
 * cancellation after confirmation. The texts are English; dates and amounts are shown and read in the formats of
 * the invoice.
 *
 * <p>Stops with an error if there is no invoice with this number (given on the command line; entered in the
 * dialog, it is asked again), if it is itself a cancellation or if it was already cancelled. Stored files that
 * cannot be read are warned about, as each of them could be the cancellation.
 *
 * <p>In a dry run the cancellation is stored as a dry run and the invoice counter is not changed; an earlier
 * cancellation of the invoice is then only a note.
 */
public final class CancellationDialog {

    /** Invoice numbers are purely numeric (see {@code FileInvoiceNumberSource}). */
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    /** Answer that leaves the reason out. */
    private static final String NO_REASON = "-";

    private final InvoiceService service;
    private final List<Customer> customers;
    private final Console console;
    private final LocalDate today;
    private final DisplayFormat format;
    private final String number;
    private final boolean dryRun;
    private final DialogSupport support;

    /**
     * @param number the number of the invoice to cancel, from the command line, or {@code null} to ask for it
     * @param format formats of the invoice, also for the input and the summary
     * @param dryRun whether to create the cancellation as a dry run (see {@link InvoiceService#generateDryRun})
     */
    public CancellationDialog(InvoiceService service, List<Customer> customers, Console console, LocalDate today,
                              DisplayFormat format, String number, boolean dryRun) {
        this.service = Objects.requireNonNull(service, "service must not be null");
        this.customers = List.copyOf(customers);
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.today = Objects.requireNonNull(today, "today must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.number = number;
        this.dryRun = dryRun;
        this.support = new DialogSupport(console, format);
        if (this.customers.isEmpty()) {
            throw new IllegalArgumentException("customers must not be empty");
        }
        if (number != null && !isNumber(number)) {
            throw new IllegalArgumentException("not an invoice number: " + number);
        }
    }

    /** Whether this can be an invoice number: digits only. */
    public static boolean isNumber(String text) {
        return NUMBER.matcher(text).matches();
    }

    /** Runs the dialog. */
    public Outcome run() {
        try {
            return dialog();
        } catch (DialogAbortedException e) {
            console.println();
            return abort();
        } catch (IOException e) {
            console.println("✘ Error: " + e.getMessage());
            return Outcome.FAILED;
        }
    }

    private Outcome dialog() throws IOException {
        if (dryRun) {
            console.println("Dry run: the cancellation is stored with the suffix -dry-run, the invoice counter is not"
                    + " changed.");
        }
        StoredInvoice original = number == null ? askOriginal() : service.loadInvoice(number);
        printOriginal(original);
        if (original.isCancellation()) {
            console.println("✘ Invoice " + original.number() + " is itself a cancellation"
                    + (original.precedingInvoice() == null ? "" : " of invoice " + original.precedingInvoice().invoiceNumber())
                    + " and cannot be cancelled.");
            return Outcome.FAILED;
        }
        Optional<Outcome> stop = checkNotCancelled(original);
        if (stop.isPresent()) {
            return stop.get();
        }

        Optional<Customer> customer = askCustomer(original);
        if (customer.isEmpty()) {
            return abort();
        }
        LocalDate cancellationDate = askCancellationDate(original);
        String reason = askReason();
        Invoice cancellation = service.prepareCancellation(original, customer.get(), cancellationDate, reason);

        printSummary(cancellation);
        if (!support.askYesNo(dryRun ? "Create the cancellation (dry run)?" : "Create the cancellation?", true)) {
            return abort();
        }
        return generate(cancellation);
    }

    /** Asks for the number until an invoice with this number is found. */
    private StoredInvoice askOriginal() throws IOException {
        while (true) {
            String answer = console.readLine("Number of the invoice to cancel: ").trim();
            if (!isNumber(answer)) {
                console.println("  Please enter the invoice number (digits only), e.g. 304.");
                continue;
            }
            try {
                return service.loadInvoice(answer);
            } catch (NoSuchInvoiceException e) {
                console.println("  " + capitalize(e.getMessage()));
            }
        }
    }

    private void printOriginal(StoredInvoice original) {
        console.println(DialogSupport.LINE);
        console.println((original.isCancellation() ? "Cancellation" : "Invoice") + " no. " + original.number()
                + " of " + format.date(original.invoiceDate()) + " to " + original.buyerName());
        console.println(row("Billing period", format.date(original.period().from()) + " – "
                + format.date(original.period().to())));
        console.println(row(format.hours(original.hours()) + " h × " + format.money(original.hourlyRate()),
                support.amount(original.netAmount())));
        console.println(row("plus " + format.vatRate(original.vatRate()) + " VAT", support.amount(original.vatAmount())));
        console.println(row("Total", support.amount(original.grossAmount())));
        console.println(DialogSupport.LINE);
    }

    /**
     * Stops if the invoice was already cancelled (in a dry run only a note); files that cannot be read have to be
     * confirmed (in a dry run only a warning).
     *
     * @return how the dialog ends, or empty to continue
     */
    private Optional<Outcome> checkNotCancelled(StoredInvoice original) throws IOException {
        InvoiceService.CancellationSearch search = service.findCancellation(original);
        if (search.cancellation().isPresent()) {
            InvoiceService.StoredFileContent cancellation = search.cancellation().get();
            String message = "Invoice " + original.number() + " was already cancelled by "
                    + cancellation.invoice().number() + ": " + cancellation.location();
            if (!dryRun) {
                console.println("✘ " + message);
                return Optional.of(Outcome.FAILED);
            }
            console.println("ℹ " + message + " (continuing, as this is a dry run)");
        }
        support.printUnreadable(search.unreadable());
        if (!dryRun && !search.unreadable().isEmpty() && !support.askYesNo("Continue anyway?", false)) {
            return Optional.of(abort());
        }
        return Optional.empty();
    }

    /**
     * The customer whose name is the buyer name of the original; if there is not exactly one, the customer is
     * chosen. A customer whose address differs from the original has to be confirmed.
     *
     * @return the customer, or empty if the address of the only matching customer was not confirmed
     */
    private Optional<Customer> askCustomer(StoredInvoice original) {
        String buyerName = original.buyerName().trim();
        List<Customer> matches = customers.stream().filter(customer -> customer.name().trim().equals(buyerName))
                .toList();
        if (matches.size() == 1) {
            Customer customer = matches.get(0);
            console.println(row("Customer", customer.id() + " (" + customer.name() + ")"));
            return confirmAddress(customer, original) ? Optional.of(customer) : Optional.empty();
        }
        console.println((matches.isEmpty() ? "ℹ No customer" : "ℹ More than one customer")
                + " in customers.yaml has the name of the buyer of invoice " + original.number() + ":");
        console.println("  " + original.buyerName());
        console.println("  " + DialogSupport.address(original.buyerAddress()));
        while (true) {
            console.println("Customer:");
            Customer customer = support.askCustomer(customers, false);
            if (confirmAddress(customer, original)) {
                return Optional.of(customer);
            }
        }
    }

    /** Whether the address is the same as on the original, or the difference was confirmed. */
    private boolean confirmAddress(Customer customer, StoredInvoice original) {
        if (customer.address().equals(original.buyerAddress())) {
            return true;
        }
        console.println("⚠ The address of " + customer.id() + " in customers.yaml differs from invoice "
                + original.number() + "; the cancellation gets the address from customers.yaml.");
        console.println(row("  Invoice " + original.number(), DialogSupport.address(original.buyerAddress())));
        console.println(row("  customers.yaml", DialogSupport.address(customer.address())));
        return support.askYesNo("Continue anyway?", false);
    }

    /**
     * Asks for the cancellation date (default today); a date before the original is asked again, a date other
     * than today has to be confirmed, otherwise it is asked again.
     */
    private LocalDate askCancellationDate(StoredInvoice original) {
        while (true) {
            LocalDate date = support.askDate("Cancellation date", today);
            if (date.isBefore(original.invoiceDate())) {
                console.println("  The cancellation date must not be before the date of invoice " + original.number()
                        + " (" + format.date(original.invoiceDate()) + ").");
                continue;
            }
            if (date.equals(today) || support.confirmWarning("The cancellation date " + format.date(date)
                    + " is not today (" + format.date(today) + ").")) {
                return date;
            }
        }
    }

    /** Returns the reason, {@code null} for none. */
    private String askReason() {
        String answer = console.readLine("Reason (optional, " + NO_REASON + " leaves it out): ").trim();
        return answer.isEmpty() || answer.equals(NO_REASON) ? null : answer;
    }

    private void printSummary(Invoice cancellation) {
        console.println(DialogSupport.LINE);
        console.println("Cancellation no. " + cancellation.number() + " to " + cancellation.customer().name());
        console.println(row("Cancels invoice", cancellation.precedingInvoice().invoiceNumber() + " of "
                + format.date(cancellation.precedingInvoice().invoiceDate())));
        console.println(row("Cancellation date", format.date(cancellation.invoiceDate())));
        console.println(row("Billing period", format.date(cancellation.period().from()) + " – "
                + format.date(cancellation.period().to())));
        console.println(row(format.hours(cancellation.hours()) + " h × " + format.money(cancellation.hourlyRate()),
                support.amount(cancellation.netAmount())));
        console.println(row("plus " + format.vatRate(cancellation.vatRate()) + " VAT",
                support.amount(cancellation.vatAmount())));
        console.println(row("Total", support.amount(cancellation.grossAmount())));
        console.println(row("Payment note", cancellation.paymentNote()));
        support.printIfPresent("Reason", cancellation.cancellationReason());
        support.printReferences(cancellation.references());
        console.println(DialogSupport.LINE);
    }

    private Outcome generate(Invoice cancellation) {
        InvoiceService.ProgressListener progress = support.progress("Cancellation");
        try {
            if (dryRun) {
                String stored = service.generateDryRun(cancellation, List.of(), progress);
                console.println("– " + Step.INCREMENT_NUMBER.number() + " Invoice number not incremented (dry run)");
                console.println();
                console.println("Dry run created: " + stored);
                console.println("The invoice counter was not changed; the next invoice or cancellation gets number "
                        + cancellation.number() + " again.");
                return Outcome.CREATED;
            }
            String stored = service.generate(cancellation, List.of(), progress);
            console.println();
            console.println("Cancellation created: " + stored);
            console.println("Create the corrected invoice, if needed, with e-invoice-generator (without cancel), and"
                    + " send both to the customer.");
            return Outcome.CREATED;
        } catch (InvoiceGenerationException e) {
            support.printFailure(e, "cancellation");
            return Outcome.FAILED;
        }
    }

    private Outcome abort() {
        console.println("Aborted, no cancellation was created.");
        return Outcome.ABORTED;
    }

    private static String row(String label, String value) {
        return DialogSupport.row(label, value);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }
}
