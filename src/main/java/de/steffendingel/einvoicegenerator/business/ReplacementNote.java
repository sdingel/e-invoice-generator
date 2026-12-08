package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The text of a replacement invoice about the invoice it replaces and its cancellation (BT-22 in the XML,
 * {@code invoice.note} in the template), {@code replacementNote} in {@code settings.yaml}, e.g.
 * {@code "Diese Rechnung ersetzt Rechnung 301 vom 03.11.2026, die mit Stornorechnung 303 vom 10.11.2026 storniert
 * wurde."}.
 *
 * <p>Placeholders: {@code {precedingInvoiceNumber}} and {@code {precedingInvoiceDate}} (number and date of the
 * replaced invoice), {@code {cancellationNumber}} and {@code {cancellationDate}} (number and date of its
 * cancellation); the dates in format {@code date} of {@link DisplayFormat}.
 */
public final class ReplacementNote extends TemplatedText {

    public static final String DEFAULT = "Diese Rechnung ersetzt Rechnung {precedingInvoiceNumber} vom"
            + " {precedingInvoiceDate}, die mit Stornorechnung {cancellationNumber} vom {cancellationDate} storniert"
            + " wurde.";

    /**
     * @param template the note, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank note, unknown placeholders or unmatched braces
     */
    public ReplacementNote(String template) {
        super("replacement note", template, DEFAULT,
                Set.of("precedingInvoiceNumber", "precedingInvoiceDate", "cancellationNumber", "cancellationDate"));
    }

    /** The note for an invoice that replaces this cancelled invoice. */
    public String format(CancelledInvoice replaced, DisplayFormat format) {
        Objects.requireNonNull(replaced, "replaced must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return replacePlaceholders(Map.of(
                "precedingInvoiceNumber", replaced.invoice().invoiceNumber(),
                "precedingInvoiceDate", format.date(replaced.invoice().invoiceDate()),
                "cancellationNumber", replaced.cancellation().invoiceNumber(),
                "cancellationDate", format.date(replaced.cancellation().invoiceDate())));
    }
}
