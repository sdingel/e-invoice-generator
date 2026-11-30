package de.steffendingel.einvoicegenerator;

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
 * <p>There is exactly one line item (hours × hourly rate) and always 19 % VAT (standard rate, category S).
 * Monetary amounts are rounded commercially (half up) to two decimal places. The payment note is formatted
 * here, so that the template and the XML use the same text.
 */
public final class InvoiceCalculator {

    /** Standard German VAT rate in percent. */
    public static final BigDecimal VAT_RATE = new BigDecimal("19");

    private static final int AMOUNT_SCALE = 2;

    private final Seller seller;
    private final InvoiceFormat format;
    private final PaymentNote paymentNote;

    /** With the default formats and payment note. */
    public InvoiceCalculator(Seller seller) {
        this(seller, InvoiceFormat.defaults(), new PaymentNote(null));
    }

    public InvoiceCalculator(Seller seller, InvoiceFormat format, PaymentNote paymentNote) {
        this.seller = Objects.requireNonNull(seller, "seller must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.paymentNote = Objects.requireNonNull(paymentNote, "paymentNote must not be null");
    }

    public Invoice calculate(InvoiceRequest request, String number) {
        Objects.requireNonNull(request, "request must not be null");
        BigDecimal hourlyRate = request.customer().hourlyRate();

        BigDecimal net = round(request.hours().multiply(hourlyRate));
        BigDecimal vat = round(net.multiply(VAT_RATE).movePointLeft(2));
        BigDecimal gross = net.add(vat);
        int paymentTermDays = request.customer().paymentTermDays();
        LocalDate dueDate = request.invoiceDate().plusDays(paymentTermDays);

        return new Invoice(number, request.invoiceDate(), dueDate, request.period(), seller, request.customer(),
                request.references(), paymentNote.format(request.invoiceDate(), dueDate, paymentTermDays, format),
                request.hours(), hourlyRate, net, VAT_RATE, vat, gross);
    }

    private static BigDecimal round(BigDecimal amount) {
        return amount.setScale(AMOUNT_SCALE, RoundingMode.HALF_UP);
    }
}
