package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Questions and output that the invoice dialog and the cancellation dialog share: yes/no questions, dates, the
 * choice of the customer, rows of the summary, the findings that prevent an invoice, and the frame of the dialog
 * (errors, abort, creating the invoice or cancellation).
 *
 * <p>The parameter {@code what} is "invoice" or "cancellation".
 */
final class DialogSupport {

    static final String LINE = "─".repeat(52);
    /** Example date for the input hints, shown in the configured format. */
    private static final LocalDate EXAMPLE_DATE = LocalDate.of(2026, 11, 9);

    private final Console console;
    private final DisplayFormat format;

    /** The questions of a dialog until it ends; {@link DialogAbortedException} aborts it. */
    interface Dialog {
        Outcome run() throws IOException, InvoiceValidationException;
    }

    DialogSupport(Console console, DisplayFormat format) {
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
    }

    /**
     * Lists the customers and asks for one by its number in the list or its ID (in any case); Enter chooses the
     * first customer.
     */
    Customer askCustomer(List<Customer> customers) {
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

    LocalDate askDate(String label, LocalDate defaultValue) {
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

    /** Shows the warning and asks whether to continue; the default is no. */
    boolean confirmWarning(String warning) {
        return confirmWarnings(List.of(warning));
    }

    /**
     * Shows the warnings and asks once whether to continue; the default is no. Without warnings nothing is asked.
     *
     * @return whether to continue
     */
    boolean confirmWarnings(List<String> warnings) {
        if (warnings.isEmpty()) {
            return true;
        }
        warnings.forEach(warning -> console.println("⚠ " + warning));
        return askYesNo("Continue anyway?", false);
    }

    /**
     * Loads the invoice or cancellation with the previous number, for {@link #orderWarning}. A file that cannot be
     * read is mentioned; then, as without such a file, the order of the dates is not checked.
     */
    Optional<Invoice> previousInvoice(InvoiceService service) throws IOException {
        Optional<InvoiceService.PreviousInvoice> previous = service.findPrevious();
        previous.flatMap(InvoiceService.PreviousInvoice::unreadable).ifPresent(reason -> console.println(
                "⚠ The dates are not checked against invoice " + previous.get().number()
                        + " (the previous number): " + reason));
        return previous.flatMap(InvoiceService.PreviousInvoice::invoice);
    }

    /**
     * A warning if the date is before the date of the invoice or cancellation with the previous number: the dates
     * must follow the order of the numbers.
     *
     * @param what     "invoice" or "cancellation"
     * @param previous the invoice or cancellation with the previous number, see {@link #previousInvoice}
     */
    Optional<String> orderWarning(String what, LocalDate date, Optional<Invoice> previous) {
        return previous.filter(invoice -> date.isBefore(invoice.invoiceDate()))
                .map(invoice -> "The " + what + " date " + format.date(date) + " is before the date of "
                        + (invoice.isCancellation() ? "cancellation " : "invoice ") + invoice.invoiceNumber()
                        + " (" + format.date(invoice.invoiceDate()) + "), which has the previous number.");
    }

    boolean askYesNo(String question, boolean defaultValue) {
        while (true) {
            String answer = console.readLine(question + (defaultValue ? " [Y/n]: " : " [y/N]: ")).trim()
                    .toLowerCase(Locale.ROOT);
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

    /** One warning line per file that could not be read. */
    void printUnreadable(List<InvoiceService.UnreadableFile> unreadable) {
        unreadable.forEach(file -> console.println("⚠ Cannot read " + file.location() + ": " + file.reason()));
    }

    /** Billing period, line item, VAT and total, e.g. "37,50 h × 95,00 €   =    3.562,50 €". */
    void printAmounts(Invoice invoice) {
        console.println(row("Billing period", format.date(invoice.period().from()) + " – "
                + format.date(invoice.period().to())));
        console.println(row(format.hours(invoice.item().quantity()) + " h × " + format.money(invoice.item().unitPrice()),
                amount(invoice.totals().netAmount())));
        console.println(row("plus " + format.vatRate(invoice.item().vatRate()) + " VAT",
                amount(invoice.totals().vatAmount())));
        console.println(row("Total", amount(invoice.totals().grossAmount())));
    }

    void printReferences(References references) {
        printIfPresent("Contract", references.contract());
        printIfPresent("Order number", references.orderNumber());
        printIfPresent("Buyer reference", references.buyerReference());
        printIfPresent("Supplier number", references.supplierNumber());
    }

    void printIfPresent(String label, String value) {
        if (value != null) {
            console.println(row(label, value));
        }
    }

    static String row(String label, String value) {
        return String.format(Locale.ROOT, "%-24s %s", label, value);
    }

    static String capitalize(String text) {
        return text.isEmpty() ? text : text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1);
    }

    /** "=   676,88 €", right-aligned so that the amounts line up. */
    String amount(BigDecimal value) {
        return String.format(Locale.ROOT, "= %13s", format.money(value));
    }

    /** "Beispielweg 2, 54321 Beispielstadt, DE" */
    static String address(Address address) {
        return address.street() + ", " + address.zip() + " " + address.city() + ", " + address.country();
    }

    /**
     * Prints the findings that prevent the invoice, one per line, and that nothing was stored.
     *
     * @param findings the findings, one per line, e.g. the message of an {@link InvoiceValidationException}
     * @param what     "invoice" or "cancellation"
     */
    void printFindings(String findings, String what) {
        console.println("✘ The " + what + " cannot be created:");
        findings.lines().forEach(finding -> console.println("  - " + finding));
        console.println("No " + what + " was stored; the invoice number is still free.");
    }

    /** Builds the invoice or cancellation from the answers; may be rejected by the model. */
    interface Preparation {
        PreparedInvoice prepare() throws IOException;
    }

    /**
     * Prepares the invoice or cancellation. If the model rejects it, e.g. because the formatted payment reference is
     * too long, prints why (a problem of the configuration, not a bug) and returns empty.
     *
     * @param what "invoice" or "cancellation"
     */
    Optional<PreparedInvoice> prepare(Preparation preparation, String what) throws IOException {
        try {
            return Optional.of(preparation.prepare());
        } catch (IllegalArgumentException e) {
            printFindings(e.getMessage(), what);
            return Optional.empty();
        }
    }

    /**
     * Prints an error, e.g. a file that cannot be written; the message says whether something was stored.
     */
    void printError(IOException e) {
        console.println("✘ Error: " + e.getMessage());
    }

    /**
     * Says at the start of a dry run how it differs from a real run.
     *
     * @param what "invoice" or "cancellation"
     */
    void printDryRun(InvoiceService service, String what) {
        console.println("Dry run: the " + what + " number gets the prefix \"" + service.dryRunPrefix() + "\", the "
                + what + " is stored with the suffix -dry-run, the invoice counter is not changed.");
    }

    /** Runs the dialog; an abort or an error ends it with a message. */
    Outcome run(Dialog dialog, String what) {
        try {
            return dialog.run();
        } catch (DialogAbortedException e) {
            console.println();
            return abort(what);
        } catch (IOException | InvoiceValidationException e) {
            console.println("✘ Error: " + e.getMessage());
            return Outcome.FAILED;
        }
    }

    Outcome abort(String what) {
        console.println("Aborted, no " + what + " was created.");
        return Outcome.ABORTED;
    }

    /** Creates the invoice or cancellation, or its dry run, and prints where it was stored or why it failed. */
    Outcome generate(InvoiceService service, PreparedInvoice prepared, boolean dryRun, String what) {
        console.println("Creating the " + what + " …");
        try {
            if (dryRun) {
                String stored = service.generateDryRun(prepared);
                console.println();
                console.println("Dry run created: " + stored);
                console.println("The invoice counter was not changed; the next invoice or cancellation gets number "
                        + service.numberWithoutDryRunPrefix(prepared, true) + " again.");
                return Outcome.CREATED;
            }
            String stored = service.generate(prepared);
            console.println();
            console.println(capitalize(what) + " created: " + stored);
            return Outcome.CREATED;
        } catch (InvoiceValidationException e) {
            printFindings(e.getMessage(), what);
            return Outcome.FAILED;
        } catch (IOException e) {
            printError(e);
            return Outcome.FAILED;
        }
    }
}
