package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Checks;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.Totals;
import de.steffendingel.einvoicegenerator.api.Unit;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Objects;

/**
 * Builds the invoice model from the request, the configuration and the invoice number, with all its texts.
 *
 * <p>There is exactly one line item (hours × hourly rate) and one VAT rate for all invoices (standard rate,
 * category S), configured as {@code vatRate} in {@code settings.yaml} (default {@link #DEFAULT_VAT_RATE}). The
 * amounts follow the calculation rule of {@link Totals#calculate}: rounded commercially (half up) to two decimal
 * places, in the currency configured as {@code currency} (default {@link #DEFAULT_CURRENCY}). The texts are
 * formatted here, so that PDF and XML show the same: the payment note becomes the payment terms, the timesheet
 * label the description of the attachment; the payment reference is formatted here too (only in the XML of the
 * built-in template).
 *
 * <p>An invoice that replaces a cancelled invoice ({@link InvoiceRequest#replaced}) refers to it (BG-3) and gets
 * the replacement note (BT-22), which also names the cancellation.
 *
 * <p>A cancellation ({@link #createCancellation}) repeats a stored invoice with the negated quantity and is
 * calculated with the same rules; as rounding half up is symmetric, its amounts are exactly the negated amounts
 * of the original.
 */
public final class InvoiceFactory {

    /** Standard German VAT rate in percent, used when {@code vatRate} is not configured. */
    public static final BigDecimal DEFAULT_VAT_RATE = new BigDecimal("19");

    /** Currency used when {@code currency} is not configured. */
    public static final String DEFAULT_CURRENCY = "EUR";

    private final Seller seller;
    private final DisplayFormat format;
    private final PaymentNote paymentNote;
    private final PaymentReference paymentReference;
    private final CancellationNote cancellationNote;
    private final ReplacementNote replacementNote;
    private final TimesheetLabel timesheetLabel;
    private final BigDecimal vatRate;
    private final String currency;

    /** With the default formats, texts, VAT rate and currency. */
    public InvoiceFactory(Seller seller) {
        this(seller, DisplayFormat.defaults(), new PaymentNote(null), new PaymentReference(null),
                new CancellationNote(null), new ReplacementNote(null), new TimesheetLabel(null), DEFAULT_VAT_RATE,
                DEFAULT_CURRENCY);
    }

    /**
     * @param seller   the seller with bank details
     * @param vatRate  VAT rate in percent for all invoices, greater than 0 and less than 100, at most two decimals
     *                 ({@code null} for {@link #DEFAULT_VAT_RATE}); trailing zeros are removed (19.00 becomes 19)
     * @param currency ISO 4217 code of the currency of all invoices, e.g. "DKK" ({@code null} or blank for
     *                 {@link #DEFAULT_CURRENCY}): three uppercase letters, known to {@link java.util.Currency} and
     *                 with exactly two decimals. It is the seller's national currency, the one the VAT is declared
     *                 in.
     * @throws IllegalArgumentException if the seller has no IBAN, or the VAT rate or the currency is invalid; the
     *                                  message starts with the name of the value, e.g. "vatRate must ..."
     */
    public InvoiceFactory(Seller seller, DisplayFormat format, PaymentNote paymentNote,
                          PaymentReference paymentReference, CancellationNote cancellationNote,
                          ReplacementNote replacementNote, TimesheetLabel timesheetLabel, BigDecimal vatRate,
                          String currency) {
        this.seller = Objects.requireNonNull(seller, "seller must not be null");
        if (seller.iban() == null) {
            // optional in the model only because a cancellation has no bank details
            throw new IllegalArgumentException("seller.iban is missing");
        }
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.paymentNote = Objects.requireNonNull(paymentNote, "paymentNote must not be null");
        this.paymentReference = Objects.requireNonNull(paymentReference, "paymentReference must not be null");
        this.cancellationNote = Objects.requireNonNull(cancellationNote, "cancellationNote must not be null");
        this.replacementNote = Objects.requireNonNull(replacementNote, "replacementNote must not be null");
        this.timesheetLabel = Objects.requireNonNull(timesheetLabel, "timesheetLabel must not be null");
        this.vatRate = vatRate == null ? DEFAULT_VAT_RATE : Checks.requireVatRate(vatRate, "vatRate");
        this.currency = currency == null || currency.isBlank() ? DEFAULT_CURRENCY : currency;
        Checks.requireCurrency(this.currency, "currency");
    }

    /** The seller of the invoices, with bank details. */
    public Seller seller() {
        return seller;
    }

    public PaymentNote paymentNote() {
        return paymentNote;
    }

    public PaymentReference paymentReference() {
        return paymentReference;
    }

    public CancellationNote cancellationNote() {
        return cancellationNote;
    }

    public ReplacementNote replacementNote() {
        return replacementNote;
    }

    public TimesheetLabel timesheetLabel() {
        return timesheetLabel;
    }

    /** The VAT rate in percent of all invoices. */
    public BigDecimal vatRate() {
        return vatRate;
    }

    /** The ISO 4217 code of the currency of all invoices. */
    public String currency() {
        return currency;
    }

    /**
     * The default billing period: the whole month before the invoice date (January → December of the previous
     * year).
     *
     * @param invoiceDate the invoice date
     * @return the whole month before the month of the invoice date
     */
    public static BillingPeriod defaultPeriod(LocalDate invoiceDate) {
        return BillingPeriod.of(YearMonth.from(invoiceDate).minusMonths(1));
    }

    /**
     * Creates an invoice: the buyer and the line item come from the customer, the timesheet is the only
     * attachment. An invoice that replaces a cancelled invoice refers to it and gets the replacement note.
     *
     * @throws IllegalArgumentException if the formatted payment reference is too long (see
     *                                  {@link Invoice#MAX_PAYMENT_REFERENCE_LENGTH}), or if the invoice replaces a
     *                                  cancelled invoice and is dated before its cancellation
     */
    public Invoice create(InvoiceRequest request, String number) {
        Objects.requireNonNull(request, "request must not be null");
        CancelledInvoice replaced = request.replaced();
        if (replaced != null && request.invoiceDate().isBefore(replaced.cancellation().invoiceDate())) {
            throw new IllegalArgumentException("the invoice date " + format.date(request.invoiceDate())
                    + " must not be before the date of cancellation " + replaced.cancellation().invoiceNumber() + " ("
                    + format.date(replaced.cancellation().invoiceDate()) + ")");
        }
        Customer customer = request.customer();
        LineItem item = new LineItem(customer.itemName(), request.hours(), Unit.HOUR, customer.hourlyRate(), vatRate);
        int paymentTermDays = customer.paymentTermDays();
        LocalDate dueDate = request.invoiceDate().plusDays(paymentTermDays);
        Attachment timesheet = new Attachment(request.timesheetFileName(),
                timesheetLabel.format(request.period().from(), format), request.timesheet());

        return new Invoice(InvoiceType.INVOICE, number, request.invoiceDate(), dueDate, request.period(), seller,
                buyer(customer), request.references(), item, currency, Totals.calculate(item),
                paymentNote.format(request.invoiceDate(), dueDate, paymentTermDays, format),
                paymentReference.format(number, request.invoiceDate(), format),
                replaced == null ? null : replaced.invoice(),
                replaced == null ? null : replacementNote.format(replaced, format), List.of(timesheet));
    }

    /**
     * Creates the full cancellation of a stored invoice: billing period, line item (with the negated quantity),
     * currency and references come from the original, the buyer and the seller (without bank details) from the
     * current configuration. A cancellation has no attachments.
     *
     * @param original         the invoice to cancel, as read back from its e-invoice
     * @param customer         the customer of the original, from the current configuration
     * @param cancellationDate the date of the cancellation, not before the date of the original
     * @param reason           why the invoice is cancelled, optional ({@code null} or blank for none)
     * @param number           the number of the cancellation, from the same counter as invoices
     * @throws IllegalArgumentException if the original is itself a cancellation or the date is before it
     */
    public Invoice createCancellation(Invoice original, Customer customer, LocalDate cancellationDate,
                                      String reason, String number) {
        Objects.requireNonNull(original, "original must not be null");
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(cancellationDate, "cancellationDate must not be null");
        if (original.isCancellation()) {
            throw new IllegalArgumentException("invoice " + original.invoiceNumber() + " is itself a cancellation of"
                    + " invoice " + original.precedingInvoice().invoiceNumber() + " and cannot be cancelled");
        }
        if (cancellationDate.isBefore(original.invoiceDate())) {
            throw new IllegalArgumentException("the cancellation date " + format.date(cancellationDate)
                    + " must not be before the date of invoice " + original.invoiceNumber() + " ("
                    + format.date(original.invoiceDate()) + ")");
        }
        LineItem originalItem = original.item();
        LineItem item = new LineItem(originalItem.name(), originalItem.quantity().negate(), originalItem.unit(),
                originalItem.unitPrice(), originalItem.vatRate());
        Totals totals = Totals.calculate(item);
        requireNegated(totals.netAmount(), original.totals().netAmount(), "net");
        requireNegated(totals.vatAmount(), original.totals().vatAmount(), "VAT");
        // so is the gross amount, as Totals guarantees gross = net + VAT
        PrecedingInvoice preceding = new PrecedingInvoice(original.invoiceNumber(), original.invoiceDate());

        return new Invoice(InvoiceType.CANCELLATION, number, cancellationDate, null, original.period(),
                seller.withoutBankDetails(), buyer(customer), original.references(), item, original.currency(),
                totals, cancellationNote.format(cancellationDate, preceding.invoiceNumber(), preceding.invoiceDate(),
                format), null, preceding, reason, List.of());
    }

    private static Buyer buyer(Customer customer) {
        return new Buyer(customer.name(), customer.address(), customer.customerNumber(), customer.email(),
                customer.contact());
    }

    /** Guards the promise that original and cancellation add up to 0. */
    private static void requireNegated(BigDecimal amount, BigDecimal original, String name) {
        if (amount.compareTo(original.negate()) != 0) {
            throw new IllegalStateException("the " + name + " amount of the cancellation " + amount.toPlainString()
                    + " is not the negated amount of the original " + original.toPlainString());
        }
    }
}
