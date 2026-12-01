package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.model.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.model.Checks.requireAnswered;
import static de.steffendingel.einvoicegenerator.model.Checks.requireNegative;
import static de.steffendingel.einvoicegenerator.model.Checks.requireNotNegative;
import static de.steffendingel.einvoicegenerator.model.Checks.requireNotPositive;
import static de.steffendingel.einvoicegenerator.model.Checks.requirePositive;
import static de.steffendingel.einvoicegenerator.model.Checks.requireText;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A fully calculated invoice or cancellation with a single line item (hours × hourly rate). Basis for both the
 * PDF and the XML. Amounts are not formatted; monetary amounts have two decimal places.
 *
 * <p>A cancellation ({@link InvoiceType#CANCELLATION}) repeats its original with the negated hours, so hours,
 * net, VAT and gross are negative (or zero) and add up to 0 with the original; the hourly rate stays positive.
 * It has no due date, refers to the original ({@code precedingInvoice}) and may give a reason.
 *
 * @param type               invoice or cancellation
 * @param dueDate            due date of an invoice; {@code null} exactly for a cancellation
 * @param references         the references on the invoice; the template and the XML both read them from here
 * @param paymentNote        the formatted payment note, e.g. "Zahlbar bis 02.12.2026 ohne Abzug." (for a
 *                           cancellation the cancellation note, e.g. "Wird mit der korrigierten Rechnung
 *                           verrechnet."); the template and the XML (BT-20) both read it from here
 * @param hours              positive for an invoice, negative for a cancellation
 * @param hourlyRate         always positive
 * @param vatRate            VAT rate in percent, e.g. 19
 * @param currency           ISO 4217 code of the currency of all amounts, e.g. "EUR"; the template
 *                           ({@code invoice.currency}) and the XML (BT-5) both read it from here
 * @param precedingInvoice   the cancelled invoice (BT-25, BT-26); set exactly for a cancellation
 * @param cancellationReason why the invoice is cancelled (BT-22), optional and only for a cancellation; a blank
 *                           reason is {@code null}
 */
public record Invoice(InvoiceType type, String number, LocalDate invoiceDate, LocalDate dueDate, BillingPeriod period,
                      Seller seller, Customer customer, References references, String paymentNote, BigDecimal hours,
                      BigDecimal hourlyRate, BigDecimal netAmount, BigDecimal vatRate, BigDecimal vatAmount,
                      BigDecimal grossAmount, String currency, PrecedingInvoice precedingInvoice,
                      String cancellationReason) {

    public Invoice {
        Objects.requireNonNull(type, "type must not be null");
        requireText(number, "number");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(seller, "seller must not be null");
        Objects.requireNonNull(customer, "customer must not be null");
        references = requireAnswered(references);
        requireText(paymentNote, "paymentNote");
        requirePositive(hourlyRate, "hourlyRate");
        requireNotNegative(vatRate, "vatRate");
        requireText(currency, "currency");
        cancellationReason = cancellationReason == null ? null : optionalText(cancellationReason.trim());
        if (type == InvoiceType.INVOICE) {
            Objects.requireNonNull(dueDate, "dueDate must not be null");
            if (dueDate.isBefore(invoiceDate)) {
                throw new IllegalArgumentException("dueDate must not be before invoiceDate");
            }
            if (precedingInvoice != null) {
                throw new IllegalArgumentException("only a cancellation has a precedingInvoice");
            }
            if (cancellationReason != null) {
                throw new IllegalArgumentException("only a cancellation has a cancellationReason");
            }
            requirePositive(hours, "hours");
            requireNotNegative(netAmount, "netAmount");
            requireNotNegative(vatAmount, "vatAmount");
            requireNotNegative(grossAmount, "grossAmount");
        } else {
            if (dueDate != null) {
                throw new IllegalArgumentException("a cancellation has no dueDate");
            }
            Objects.requireNonNull(precedingInvoice, "precedingInvoice of a cancellation must not be null");
            if (invoiceDate.isBefore(precedingInvoice.date())) {
                throw new IllegalArgumentException("invoiceDate of a cancellation must not be before the date of"
                        + " the cancelled invoice: " + invoiceDate + " < " + precedingInvoice.date());
            }
            requireNegative(hours, "hours of a cancellation");
            requireNotPositive(netAmount, "netAmount of a cancellation");
            requireNotPositive(vatAmount, "vatAmount of a cancellation");
            requireNotPositive(grossAmount, "grossAmount of a cancellation");
        }
        if (netAmount.add(vatAmount).compareTo(grossAmount) != 0) {
            throw new IllegalArgumentException("grossAmount must equal netAmount + vatAmount");
        }
    }

    /** Whether this is a cancellation; {@code invoice.cancellation} in the template. */
    public boolean isCancellation() {
        return type == InvoiceType.CANCELLATION;
    }
}
