package de.steffendingel.einvoicegenerator;

import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.InvoiceType;
import de.steffendingel.einvoicegenerator.model.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.model.Seller;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;

/**
 * Step ①: calculates an invoice from the request and the invoice number.
 *
 * <p>There is exactly one line item (hours × hourly rate) and one VAT rate for all invoices (standard rate,
 * category S), configured as {@code vatRate} in {@code settings.yaml} (default 19 %, see
 * {@link Settings#vatRate()}). Monetary amounts are rounded commercially (half up) to two decimal places,
 * in the currency configured as {@code currency} (default EUR, see {@link Settings#currency()}). The payment
 * note is formatted here, so that the template and the XML use the same text.
 *
 * <p>A cancellation ({@link #calculateCancellation}) repeats a stored invoice with the negated hours and is
 * calculated with the same rules; as rounding half up is symmetric, its amounts are exactly the negated amounts
 * of the original. VAT rate and currency come from the original, not from the configuration.
 */
public final class InvoiceCalculator {

    private static final int AMOUNT_SCALE = 2;

    private final Seller seller;
    private final InvoiceFormat format;
    private final PaymentNote paymentNote;
    private final CancellationNote cancellationNote;
    private final BigDecimal vatRate;
    private final String currency;

    /** With the default formats, notes, VAT rate and currency. */
    public InvoiceCalculator(Seller seller) {
        this(seller, InvoiceFormat.defaults(), new PaymentNote(null), new CancellationNote(null),
                Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY);
    }

    /**
     * @param vatRate  VAT rate in percent, e.g. 19 (validated by {@link Settings})
     * @param currency ISO 4217 code, e.g. "EUR" (validated by {@link Settings})
     */
    public InvoiceCalculator(Seller seller, InvoiceFormat format, PaymentNote paymentNote,
                             CancellationNote cancellationNote, BigDecimal vatRate, String currency) {
        this.seller = Objects.requireNonNull(seller, "seller must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.paymentNote = Objects.requireNonNull(paymentNote, "paymentNote must not be null");
        this.cancellationNote = Objects.requireNonNull(cancellationNote, "cancellationNote must not be null");
        this.vatRate = Objects.requireNonNull(vatRate, "vatRate must not be null");
        this.currency = Objects.requireNonNull(currency, "currency must not be null");
    }

    public Invoice calculate(InvoiceRequest request, String number) {
        Objects.requireNonNull(request, "request must not be null");
        BigDecimal hourlyRate = request.customer().hourlyRate();

        BigDecimal net = round(request.hours().multiply(hourlyRate));
        BigDecimal vat = round(net.multiply(vatRate).movePointLeft(2));
        BigDecimal gross = net.add(vat);
        int paymentTermDays = request.customer().paymentTermDays();
        LocalDate dueDate = request.invoiceDate().plusDays(paymentTermDays);

        return new Invoice(InvoiceType.INVOICE, number, request.invoiceDate(), dueDate, request.period(), seller,
                request.customer(), request.references(),
                paymentNote.format(request.invoiceDate(), dueDate, paymentTermDays, format),
                request.hours(), hourlyRate, net, vatRate, vat, gross, currency, null, null);
    }

    /**
     * Calculates the full cancellation of a stored invoice: billing period, hours (negated), hourly rate, VAT
     * rate, currency and references come from the original, the customer (address, item text) and the seller
     * from the current configuration.
     *
     * @param original         the invoice to cancel, as read back from its e-invoice
     * @param customer         the customer of the original, from the current configuration
     * @param cancellationDate the date of the cancellation, not before the date of the original
     * @param reason           why the invoice is cancelled, optional ({@code null} or blank for none)
     * @param number           the number of the cancellation, from the same counter as invoices
     * @throws IllegalArgumentException if the original is itself a cancellation or the date is before it
     */
    public Invoice calculateCancellation(StoredInvoice original, Customer customer, LocalDate cancellationDate,
                                         String reason, String number) {
        Objects.requireNonNull(original, "original must not be null");
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(cancellationDate, "cancellationDate must not be null");
        if (original.isCancellation()) {
            throw new IllegalArgumentException("invoice " + original.number() + " is itself a cancellation"
                    + (original.precedingInvoice() == null ? "" : " of invoice " + original.precedingInvoice().number())
                    + " and cannot be cancelled");
        }
        if (cancellationDate.isBefore(original.invoiceDate())) {
            throw new IllegalArgumentException("the cancellation date " + format.date(cancellationDate)
                    + " must not be before the date of invoice " + original.number() + " ("
                    + format.date(original.invoiceDate()) + ")");
        }
        BigDecimal hours = original.hours().negate();
        BigDecimal net = round(hours.multiply(original.hourlyRate()));
        BigDecimal vat = round(net.multiply(original.vatRate()).movePointLeft(2));
        BigDecimal gross = net.add(vat);
        requireNegated(net, original.netAmount(), "net");
        requireNegated(vat, original.vatAmount(), "VAT");
        requireNegated(gross, original.grossAmount(), "gross");
        PrecedingInvoice preceding = new PrecedingInvoice(original.number(), original.invoiceDate());

        return new Invoice(InvoiceType.CANCELLATION, number, cancellationDate, null, original.period(), seller,
                customer, original.references(), cancellationNote.format(cancellationDate, preceding, format),
                hours, original.hourlyRate(), net, original.vatRate(), vat, gross, original.currency(), preceding,
                reason);
    }

    /** Guards the promise that original and cancellation add up to 0. */
    private static void requireNegated(BigDecimal amount, BigDecimal original, String name) {
        if (amount.compareTo(original.negate()) != 0) {
            throw new IllegalStateException("the " + name + " amount of the cancellation " + amount.toPlainString()
                    + " is not the negated amount of the original " + original.toPlainString());
        }
    }

    private static BigDecimal round(BigDecimal amount) {
        return amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }
}
