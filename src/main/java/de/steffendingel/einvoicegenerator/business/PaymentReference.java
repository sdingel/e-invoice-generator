package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The payment reference of an invoice (BT-83 in the XML, {@code invoice.paymentReference} in the template),
 * {@code paymentReference} in {@code settings.yaml}, e.g. {@code "Rechnung {invoiceNumber} vom {invoiceDate}"}:
 * banking software of the buyer can take it as the remittance information of the transfer, so that the payment
 * can be matched to the invoice automatically. A cancellation has none.
 *
 * <p>Placeholders: {@code {invoiceNumber}} and {@code {invoiceDate}} in format {@code date} of
 * {@link DisplayFormat}. The length of the result is checked by the model
 * ({@link de.steffendingel.einvoicegenerator.api.Invoice#MAX_PAYMENT_REFERENCE_LENGTH}), not here.
 */
public final class PaymentReference extends TemplatedText {

    public static final String DEFAULT = "Rechnung {invoiceNumber} vom {invoiceDate}";

    /**
     * @param template the reference, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException for a blank reference, unknown placeholders or unmatched braces
     */
    public PaymentReference(String template) {
        super("payment reference", template, DEFAULT, Set.of("invoiceNumber", "invoiceDate"));
    }

    /** The reference for the invoice with this number and date. */
    public String format(String invoiceNumber, LocalDate invoiceDate, DisplayFormat format) {
        Objects.requireNonNull(invoiceNumber, "invoiceNumber must not be null");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(format, "format must not be null");
        return replacePlaceholders(Map.of(
                "invoiceNumber", invoiceNumber,
                "invoiceDate", format.date(invoiceDate)));
    }
}
