package de.steffendingel.einvoicegenerator.cli;

import de.steffendingel.einvoicegenerator.InvoiceGenerationException;
import de.steffendingel.einvoicegenerator.InvoiceService;
import de.steffendingel.einvoicegenerator.Step;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.model.Address;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.References;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Questions and output that the invoice dialog and the cancellation dialog share: yes/no questions, dates, the
 * choice of the customer, rows of the summary and the progress of the steps.
 */
final class DialogSupport {

    static final String LINE = "─".repeat(52);
    /** Example date for the input hints, shown in the configured format. */
    private static final LocalDate EXAMPLE_DATE = LocalDate.of(2026, 11, 9);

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

    private final Console console;
    private final InvoiceFormat format;

    DialogSupport(Console console, InvoiceFormat format) {
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
    }

    /**
     * Lists the customers and asks for one by its number in the list or its ID (in any case).
     *
     * @param withDefault whether Enter chooses the first customer
     */
    Customer askCustomer(List<Customer> customers, boolean withDefault) {
        for (int i = 0; i < customers.size(); i++) {
            Customer customer = customers.get(i);
            console.println(String.format(Locale.ROOT, "  %d) %-12s %s", i + 1, customer.id(), customer.name()));
        }
        while (true) {
            String answer = console.readLine(withDefault ? "Choice [1]: " : "Choice: ").trim();
            if (answer.isEmpty() && withDefault) {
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
        console.println("⚠ " + warning);
        return askYesNo("Continue anyway?", false);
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

    /** "=   676,88 €", right-aligned so that the amounts line up. */
    String amount(BigDecimal value) {
        return String.format(Locale.ROOT, "= %13s", format.money(value));
    }

    /** "Beispielweg 2, 54321 Beispielstadt, DE" */
    static String address(Address address) {
        return address.street() + ", " + address.zip() + " " + address.city() + ", " + address.country();
    }

    /**
     * Prints each completed step, e.g. "✔ ⑥ PDF/A-3b checked".
     *
     * @param what "Invoice" or "Cancellation", for step ⑩
     */
    InvoiceService.ProgressListener progress(String what) {
        return step -> console.println("✔ " + step.number() + " "
                + (step == Step.STORE_INVOICE ? what + " stored" : STEP_TEXTS.get(step)));
    }

    /**
     * Prints the failed step, its problems and whether something was stored.
     *
     * @param what "invoice" or "cancellation"
     */
    void printFailure(InvoiceGenerationException e, String what) {
        console.println("✘ Error in step " + e.getMessage());
        e.problems().forEach(problem -> console.println("  - " + problem));
        console.println(e.step() == Step.INCREMENT_NUMBER
                ? "The " + what + " was stored, but the invoice counter was not incremented (see above)."
                : "No " + what + " was stored; the invoice number is still free.");
    }
}
