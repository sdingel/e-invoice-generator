package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireCurrency;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * An invoice or a cancellation with its complete business content: the XML is determined by this model alone.
 * Every value in the XML is a value of the model (including the texts built from the configuration, such as the
 * payment terms and the descriptions of the attachments) or follows from it by a fixed rule of the format.
 * Texts that are in the XML are fields of the model (e.g. the sentence of a replacement invoice about the invoice it
 * replaces); texts that are only in the PDF (e.g. the sentence of a cancellation about the cancelled invoice) are part
 * of the template.
 *
 * <p>The canonical constructor checks the business rules, so that every instance, whether built by the business
 * layer or read from a document, is an invoice this tool can have written:
 * <ul>
 *   <li>An <b>invoice</b> has a due date that is not before the invoice date, a positive quantity, a seller with
 *       bank details. A <b>replacement invoice</b>, created after a cancellation, also
 *       refers to the cancelled invoice ({@code precedingInvoice}), has the text about it ({@code note}) and is not
 *       dated before it; an invoice has both or neither.</li>
 *   <li>A <b>cancellation</b> repeats its original with the negated quantity, so quantity and amounts are
 *       negative; it has no due date, no payment reference, no attachments and no bank details of the seller (see
 *       {@link Seller}),
 *       refers to the original ({@code precedingInvoice}), is not dated before it and may give a reason.</li>
 *   <li>The totals are exactly those calculated from the line item ({@link Totals#calculate(LineItem)}).</li>
 * </ul>
 *
 * @param type               invoice or cancellation
 * @param invoiceNumber      invoice number (BT-1)
 * @param invoiceDate        invoice date (BT-2)
 * @param dueDate            due date (BT-9) of an invoice; {@code null} exactly for a cancellation
 * @param period             billing period (BT-73, BT-74); the XML also gives its last day as the actual
 *                           delivery date (BT-72)
 * @param seller             the seller; also the contact of the invoice; with bank details exactly for an invoice
 * @param buyer              the buyer
 * @param references         references (BT-10, BT-12, BT-13, BT-29); {@link References#NONE} for none
 * @param item               the single line item
 * @param currency           ISO 4217 code of the currency of all amounts (BT-5), e.g. "EUR"; only currencies with
 *                           two decimals
 * @param totals             net, VAT and gross amount
 * @param paymentTerms       payment terms (BT-20), e.g. "Ich bitte um Überweisung des Betrags bis zum
 *                           02.12.2026 auf das angegebene Konto."; for a cancellation the cancellation note,
 *                           e.g. "Wird mit der korrigierten Rechnung verrechnet."
 * @param paymentReference   remittance information of the transfer (BT-83), e.g. "Rechnung 302 vom 02.11.2026", at
 *                           most {@value #MAX_PAYMENT_REFERENCE_LENGTH} characters (the limit of the SEPA
 *                           remittance information); optional and only for an invoice, as a cancellation has no
 *                           payment instructions (BG-16). Invoices created before #107 have none. A blank reference
 *                           is {@code null}
 * @param precedingInvoice   the cancelled invoice (BT-25, BT-26): for a cancellation the invoice it cancels
 *                           (required), for an invoice the cancelled invoice it replaces (optional)
 * @param note               invoice note (BT-22), its meaning depends on the type: for a cancellation why the invoice
 *                           is cancelled (optional), for an invoice the text that refers to the replaced invoice and
 *                           its cancellation, e.g. "Diese Rechnung ersetzt Rechnung 301 vom 03.11.2026, die mit
 *                           Stornorechnung 303 vom 10.11.2026 storniert wurde." (exactly with
 *                           {@code precedingInvoice}); a blank note is {@code null}
 * @param attachments        attached documents (BG-24) with unique file names; none for a cancellation
 */
public record Invoice(InvoiceType type, String invoiceNumber, LocalDate invoiceDate, LocalDate dueDate,
                      BillingPeriod period, Seller seller, Buyer buyer, References references,
                      LineItem item, String currency, Totals totals, String paymentTerms,
                      String paymentReference, PrecedingInvoice precedingInvoice, String note,
                      List<Attachment> attachments) {

    /** The maximum length of the payment reference: the SEPA remittance information has 140 characters. */
    public static final int MAX_PAYMENT_REFERENCE_LENGTH = 140;

    public Invoice {
        Objects.requireNonNull(type, "type must not be null");
        requireText(invoiceNumber, "invoiceNumber");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(seller, "seller must not be null");
        Objects.requireNonNull(buyer, "buyer must not be null");
        Objects.requireNonNull(references, "references must not be null");
        Objects.requireNonNull(item, "item must not be null");
        requireCurrency(currency, "currency");
        Objects.requireNonNull(totals, "totals must not be null");
        requireText(paymentTerms, "paymentTerms");
        paymentReference = optionalText(paymentReference);
        if (paymentReference != null) {
            int length = paymentReference.codePointCount(0, paymentReference.length());
            if (length > MAX_PAYMENT_REFERENCE_LENGTH) {
                throw new IllegalArgumentException("paymentReference must be at most " + MAX_PAYMENT_REFERENCE_LENGTH
                        + " characters (SEPA remittance information), but has " + length + ": " + paymentReference);
            }
        }
        note = optionalText(note);
        Objects.requireNonNull(attachments, "attachments must not be null");
        attachments = List.copyOf(attachments); // also rejects null elements

        if (type == InvoiceType.INVOICE) {
            Objects.requireNonNull(dueDate, "dueDate must not be null");
            if (dueDate.isBefore(invoiceDate)) {
                throw new IllegalArgumentException("dueDate must not be before invoiceDate: " + dueDate + " < "
                        + invoiceDate);
            }
            if ((precedingInvoice == null) != (note == null)) {
                throw new IllegalArgumentException("an invoice has a precedingInvoice and a note both or neither");
            }
            if (precedingInvoice != null && invoiceDate.isBefore(precedingInvoice.invoiceDate())) {
                throw new IllegalArgumentException("invoiceDate must not be before the date of the replaced invoice: "
                        + invoiceDate + " < " + precedingInvoice.invoiceDate());
            }
            if (item.quantity().signum() <= 0) {
                throw new IllegalArgumentException("quantity must be positive: " + item.quantity().toPlainString());
            }
            if (seller.iban() == null) {
                throw new IllegalArgumentException("the seller of an invoice must have an iban");
            }
        } else {
            if (dueDate != null) {
                throw new IllegalArgumentException("a cancellation has no dueDate");
            }
            if (paymentReference != null) {
                throw new IllegalArgumentException("a cancellation has no paymentReference");
            }
            Objects.requireNonNull(precedingInvoice, "precedingInvoice of a cancellation must not be null");
            if (invoiceDate.isBefore(precedingInvoice.invoiceDate())) {
                throw new IllegalArgumentException("invoiceDate of a cancellation must not be before the date of"
                        + " the cancelled invoice: " + invoiceDate + " < " + precedingInvoice.invoiceDate());
            }
            if (item.quantity().signum() >= 0) {
                throw new IllegalArgumentException("quantity of a cancellation must be negative: "
                        + item.quantity().toPlainString());
            }
            if (!attachments.isEmpty()) {
                throw new IllegalArgumentException("a cancellation has no attachments");
            }
            if (seller.iban() != null) {
                throw new IllegalArgumentException("the seller of a cancellation has no bank details");
            }
        }
        requireCalculatedTotals(totals, item);
        requireUniqueFileNames(attachments);
    }

    /**
     * Whether this is a cancellation; used by the template as {@code invoice.cancellation}.
     *
     * @return {@code true} for {@link InvoiceType#CANCELLATION}
     */
    public boolean isCancellation() {
        return type == InvoiceType.CANCELLATION;
    }

    private static void requireCalculatedTotals(Totals totals, LineItem item) {
        Totals expected = Totals.calculate(item);
        requireEqual(totals.netAmount(), expected.netAmount(), "netAmount", "quantity × unitPrice");
        requireEqual(totals.vatAmount(), expected.vatAmount(), "vatAmount", "netAmount × vatRate / 100");
        // gross = net + VAT is checked by Totals itself
    }

    private static void requireEqual(BigDecimal actual, BigDecimal expected, String name, String rule) {
        if (actual.compareTo(expected) != 0) {
            throw new IllegalArgumentException(name + " must be " + rule + " = " + expected.toPlainString()
                    + ", but is " + actual.toPlainString());
        }
    }

    private static void requireUniqueFileNames(List<Attachment> attachments) {
        Set<String> fileNames = new HashSet<>();
        for (Attachment attachment : attachments) {
            if (!fileNames.add(attachment.fileName())) {
                throw new IllegalArgumentException("the file names of the attachments must be unique: "
                        + attachment.fileName());
            }
        }
    }
}
