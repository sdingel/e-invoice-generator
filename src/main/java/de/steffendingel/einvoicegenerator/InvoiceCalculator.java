package de.steffendingel.einvoicegenerator;

import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.Seller;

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
 */
public final class InvoiceCalculator {

    private static final int AMOUNT_SCALE = 2;

    private final Seller seller;
    private final InvoiceFormat format;
    private final PaymentNote paymentNote;
    private final BigDecimal vatRate;
    private final String currency;

    /** With the default formats, payment note, VAT rate and currency. */
    public InvoiceCalculator(Seller seller) {
        this(seller, InvoiceFormat.defaults(), new PaymentNote(null), Settings.DEFAULT_VAT_RATE,
                Settings.DEFAULT_CURRENCY);
    }

    /**
     * @param vatRate  VAT rate in percent, e.g. 19 (validated by {@link Settings})
     * @param currency ISO 4217 code, e.g. "EUR" (validated by {@link Settings})
     */
    public InvoiceCalculator(Seller seller, InvoiceFormat format, PaymentNote paymentNote, BigDecimal vatRate,
                             String currency) {
        this.seller = Objects.requireNonNull(seller, "seller must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.paymentNote = Objects.requireNonNull(paymentNote, "paymentNote must not be null");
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

        return new Invoice(number, request.invoiceDate(), dueDate, request.period(), seller, request.customer(),
                request.references(), paymentNote.format(request.invoiceDate(), dueDate, paymentTermDays, format),
                request.hours(), hourlyRate, net, vatRate, vat, gross, currency);
    }

    private static BigDecimal round(BigDecimal amount) {
        return amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }
}
