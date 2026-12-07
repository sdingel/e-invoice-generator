package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The payment note of a cancellation (BT-20 in the XML, {@code invoice.paymentTerms} in the template),
 * {@code cancellationNote} in {@code settings.yaml}, e.g. {@code "Wird mit der korrigierten Rechnung
 * verrechnet."}. The model requires the payment terms for cancellations too (see "Texts in the model" in
 * {@code docs/architecture.md}).
 *
 * <p>Placeholders: {@code {invoiceDate}} (the date of the cancellation), {@code {precedingInvoiceNumber}} and
 * {@code {precedingInvoiceDate}} (number and date of the cancelled invoice); the dates in format {@code date} of
 * {@link DisplayFormat}. A cancellation has no due date.
 */
public final class CancellationNote extends TemplatedText {

    public static final String DEFAULT = "Wird mit der korrigierten Rechnung verrechnet.";

    /**
     * @param template the note, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank note, unknown placeholders or unmatched braces
     */
    public CancellationNote(String template) {
        super("cancellation note", template, DEFAULT,
                Set.of("invoiceDate", "precedingInvoiceNumber", "precedingInvoiceDate"));
    }

    /**
     * The note for a cancellation of this date that cancels the preceding invoice with this number and date.
     */
    public String format(LocalDate invoiceDate, String precedingInvoiceNumber, LocalDate precedingInvoiceDate,
                         DisplayFormat format) {
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(precedingInvoiceNumber, "precedingInvoiceNumber must not be null");
        Objects.requireNonNull(precedingInvoiceDate, "precedingInvoiceDate must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return replacePlaceholders(Map.of(
                "invoiceDate", format.date(invoiceDate),
                "precedingInvoiceNumber", precedingInvoiceNumber,
                "precedingInvoiceDate", format.date(precedingInvoiceDate)));
    }
}
