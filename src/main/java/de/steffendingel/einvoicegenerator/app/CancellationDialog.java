package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.app.InteractiveDialog.Outcome;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.NoSuchInvoiceException;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The dialog of {@code e-invoice-generator cancel}: cancels a stored invoice completely. Asks for the number of
 * the invoice (unless it was given on the command line), shows the original, finds its customer in the current
 * configuration by the customer number of the buyer, asks for the cancellation date and an optional reason, shows a
 * summary and creates the cancellation after confirmation. The texts are English; dates and amounts are shown and read in the formats of
 * the invoice.
 *
 * <p>Stops with an error if there is no invoice with this number (given on the command line; entered in the
 * dialog, it is asked again), if it is itself a cancellation, if it was already cancelled or if no customer has the
 * customer number of its buyer. Stored files that cannot be read are warned about, as each of them could be the
 * cancellation.
 *
 * <p>The cancellation gets buyer and seller from the current configuration, everything else from the original
 * (decided in #82). If the buyer (name, address, contact, e-mail) or the seller (name, address, VAT ID) in the
 * configuration differs from the original, the differences are shown and have to be confirmed.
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
        } catch (IOException | InvoiceValidationException e) {
            console.println("✘ Error: " + e.getMessage());
            return Outcome.FAILED;
        }
    }

    private Outcome dialog() throws IOException, InvoiceValidationException {
        if (dryRun) {
            console.println("Dry run: the cancellation is stored with the suffix -dry-run, the invoice counter is not"
                    + " changed.");
        }
        Invoice original = number == null ? askOriginal() : service.loadInvoice(number);
        printOriginal(original);
        if (original.isCancellation()) {
            console.println("✘ Invoice " + original.invoiceNumber() + " is itself a cancellation of invoice "
                    + original.precedingInvoice().invoiceNumber() + " and cannot be cancelled.");
            return Outcome.FAILED;
        }
        Optional<Outcome> stop = checkNotCancelled(original);
        if (stop.isPresent()) {
            return stop.get();
        }

        Optional<Customer> customer = findCustomer(original);
        if (customer.isEmpty()) {
            return Outcome.FAILED;
        }
        if (!confirmDifferences(original, customer.get())) {
            return abort();
        }
        LocalDate cancellationDate = askCancellationDate(original);
        String reason = askReason();
        PreparedInvoice cancellation = service.prepareCancellation(original, customer.get(), cancellationDate, reason);

        printSummary(cancellation.invoice());
        if (!support.askYesNo(dryRun ? "Create the cancellation (dry run)?" : "Create the cancellation?", true)) {
            return abort();
        }
        return generate(cancellation);
    }

    /** Asks for the number until an invoice with this number is found. */
    private Invoice askOriginal() throws IOException, InvoiceValidationException {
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

    private void printOriginal(Invoice original) {
        console.println(DialogSupport.LINE);
        console.println((original.isCancellation() ? "Cancellation" : "Invoice") + " no. " + original.invoiceNumber()
                + " of " + format.date(original.invoiceDate()) + " to " + original.buyer().name());
        support.printAmounts(original);
        console.println(DialogSupport.LINE);
    }

    /**
     * Stops if the invoice was already cancelled (in a dry run only a note); files that cannot be read have to be
     * confirmed (in a dry run only a warning).
     *
     * @return how the dialog ends, or empty to continue
     */
    private Optional<Outcome> checkNotCancelled(Invoice original) throws IOException {
        InvoiceService.CancellationSearch search = service.findCancellation(original);
        if (search.cancellation().isPresent()) {
            InvoiceService.StoredFileContent cancellation = search.cancellation().get();
            String message = "Invoice " + original.invoiceNumber() + " was already cancelled by "
                    + cancellation.invoice().invoiceNumber() + ": " + cancellation.location();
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
     * The customer with the customer number of the buyer of the original; prints an error if there is none (there is
     * at most one, as customer numbers are unique in {@code customers.yaml}).
     */
    private Optional<Customer> findCustomer(Invoice original) {
        Optional<Customer> customer = customers.stream().filter(c -> c.isBuyerOf(original)).findFirst();
        if (customer.isEmpty()) {
            console.println("✘ No customer in customers.yaml has the customer number "
                    + original.buyer().customerNumber() + " of the buyer of invoice " + original.invoiceNumber() + " ("
                    + original.buyer().name() + "). Was the customer number changed? It identifies the customer and"
                    + " must not be changed once it was used on an invoice.");
            return Optional.empty();
        }
        console.println(row("Customer", customer.get().id() + " (" + customer.get().name() + ")"));
        return customer;
    }

    /** A value of buyer or seller that differs between the original and the current configuration. */
    private record Difference(String label, String original, String current) {}

    /**
     * Whether buyer and seller in the configuration are the same as on the original, or the differences were
     * confirmed.
     */
    private boolean confirmDifferences(Invoice original, Customer customer) {
        Buyer buyer = original.buyer();
        Seller seller = original.seller();
        Seller current = service.seller();
        List<Difference> differences = Stream.of(
                        new Difference("Buyer name", buyer.name(), customer.name()),
                        new Difference("Buyer address", DialogSupport.address(buyer.address()),
                                DialogSupport.address(customer.address())),
                        new Difference("Buyer contact", buyer.contact(), customer.contact()),
                        new Difference("Buyer e-mail", buyer.email(), customer.email()),
                        new Difference("Seller name", seller.name(), current.name()),
                        new Difference("Seller address", DialogSupport.address(seller.address()),
                                DialogSupport.address(current.address())),
                        new Difference("Seller VAT ID", seller.vatId(), current.vatId()))
                .filter(difference -> !Objects.equals(difference.original(), difference.current()))
                .toList();
        if (differences.isEmpty()) {
            return true;
        }
        console.println("⚠ The configuration differs from invoice " + original.invoiceNumber() + "; the cancellation"
                + " gets buyer and seller from the configuration:");
        for (Difference difference : differences) {
            console.println("  " + difference.label() + ":");
            console.println(row("    Invoice " + original.invoiceNumber(), orNone(difference.original())));
            console.println(row("    Configuration", orNone(difference.current())));
        }
        return support.askYesNo("Continue anyway?", false);
    }

    private static String orNone(String value) {
        return value == null ? "(none)" : value;
    }

    /**
     * Asks for the cancellation date (default today); a date before the original is asked again, a date other
     * than today has to be confirmed, otherwise it is asked again.
     */
    private LocalDate askCancellationDate(Invoice original) {
        while (true) {
            LocalDate date = support.askDate("Cancellation date", today);
            if (date.isBefore(original.invoiceDate())) {
                console.println("  The cancellation date must not be before the date of invoice " + original.invoiceNumber()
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
        console.println("Cancellation no. " + cancellation.invoiceNumber() + " to " + cancellation.buyer().name());
        console.println(row("Cancels invoice", cancellation.precedingInvoice().invoiceNumber() + " of "
                + format.date(cancellation.precedingInvoice().invoiceDate())));
        console.println(row("Cancellation date", format.date(cancellation.invoiceDate())));
        support.printAmounts(cancellation);
        console.println(row("Payment note", cancellation.paymentTerms()));
        support.printIfPresent("Reason", cancellation.cancellationReason());
        support.printReferences(cancellation.references());
        console.println(DialogSupport.LINE);
    }

    private Outcome generate(PreparedInvoice cancellation) {
        console.println("Creating the cancellation …");
        try {
            if (dryRun) {
                String stored = service.generateDryRun(cancellation);
                console.println();
                console.println("Dry run created: " + stored);
                console.println("The invoice counter was not changed; the next invoice or cancellation gets number "
                        + cancellation.invoice().invoiceNumber() + " again.");
                return Outcome.CREATED;
            }
            String stored = service.generate(cancellation);
            console.println();
            console.println("Cancellation created: " + stored);
            console.println("Create the corrected invoice, if needed, with e-invoice-generator (without cancel), and"
                    + " send both to the customer.");
            return Outcome.CREATED;
        } catch (InvoiceValidationException e) {
            support.printFindings(e, "cancellation");
            return Outcome.FAILED;
        } catch (IOException e) {
            support.printError(e);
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
