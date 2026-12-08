package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The payment note of the invoice (BT-20 in the XML, {@code invoice.paymentTerms} in the template),
 * {@code paymentNote} in {@code settings.yaml}, e.g.
 * {@code "Ich bitte um Überweisung des Rechnungsbetrags bis zum {dueDate} auf das angegebene Konto."}. The default
 * addresses nobody directly, so that it fits customers addressed with "Sie" as well as with "du".
 *
 * <p>Placeholders: {@code {dueDate}} and {@code {invoiceDate}} in format {@code date} of
 * {@link DisplayFormat}, {@code {paymentTermDays}} (the payment term of the customer in days).
 */
public final class PaymentNote extends TemplatedText {

    public static final String DEFAULT =
            "Ich bitte um Überweisung des Rechnungsbetrags bis zum {dueDate} auf das angegebene Konto.";

    /**
     * @param template the note, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank note, unknown placeholders or unmatched braces
     */
    public PaymentNote(String template) {
        super("payment note", template, DEFAULT,
                Set.of("dueDate", "invoiceDate", "paymentTermDays"));
    }

    /** The note for an invoice with these dates. */
    public String format(LocalDate invoiceDate, LocalDate dueDate, int paymentTermDays, DisplayFormat format) {
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(dueDate, "dueDate must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return replacePlaceholders(Map.of(
                "dueDate", format.date(dueDate),
                "invoiceDate", format.date(invoiceDate),
                "paymentTermDays", Integer.toString(paymentTermDays)));
    }
}
