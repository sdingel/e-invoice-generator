package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.Totals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * The data of an e-invoice that was read back from its XML, e.g. to cancel it. Holds only what the XML
 * says about the invoice itself; due date, payment note, item text, seller and the contact data of the
 * buyer are not included (they come from the current configuration where needed).
 *
 * <p>A cancellation (type code 384, see {@link InvoiceType#CANCELLATION}) has negative hours and amounts and
 * refers to the cancelled invoice ({@code precedingInvoice}); the reader checks that the type code, the sign of
 * the hours and the preceding invoice fit together.
 *
 * <p>The amounts follow the calculation rule of the tool ({@link Totals#calculate}): net = hours ×
 * hourly rate, VAT = net × VAT rate / 100, both rounded half up to two decimals, and gross = net + VAT. All
 * amounts have exactly two decimals.
 *
 * @param typeCode         invoice type code (BT-3), e.g. "380" for a commercial invoice or "384" for a
 *                         cancellation
 * @param number           invoice number (BT-1)
 * @param invoiceDate      invoice date (BT-2)
 * @param period           billing period (BT-73, BT-74)
 * @param hours            invoiced quantity in hours (BT-129)
 * @param hourlyRate       net price per hour (BT-146)
 * @param vatRate          VAT rate in percent (BT-152), e.g. 19
 * @param currency         ISO 4217 code of the currency (BT-5), e.g. "EUR"
 * @param netAmount        total without VAT (BT-109)
 * @param vatAmount        total VAT (BT-110)
 * @param grossAmount      total with VAT (BT-112)
 * @param references       buyer reference (BT-10), contract (BT-12), order number (BT-13) and supplier number
 *                         (BT-29); {@link References#NONE} for {@code null}
 * @param buyerName        name of the buyer (BT-44)
 * @param buyerAddress     postal address of the buyer (BG-8)
 * @param precedingInvoice the invoice this one refers to (BT-25, BT-26), or {@code null}
 */
public record StoredInvoice(String typeCode, String number, LocalDate invoiceDate, BillingPeriod period,
                            BigDecimal hours, BigDecimal hourlyRate, BigDecimal vatRate, String currency,
                            BigDecimal netAmount, BigDecimal vatAmount, BigDecimal grossAmount,
                            References references, String buyerName, Address buyerAddress,
                            PrecedingInvoice precedingInvoice) {

    private static final int AMOUNT_SCALE = 2;

    public StoredInvoice {
        requireText(typeCode, "typeCode");
        requireText(number, "number");
        Objects.requireNonNull(invoiceDate, "invoiceDate must not be null");
        Objects.requireNonNull(period, "period must not be null");
        Objects.requireNonNull(hours, "hours must not be null");
        Objects.requireNonNull(hourlyRate, "hourlyRate must not be null");
        Objects.requireNonNull(vatRate, "vatRate must not be null");
        requireText(currency, "currency");
        requireTwoDecimals(netAmount, "netAmount");
        requireTwoDecimals(vatAmount, "vatAmount");
        requireTwoDecimals(grossAmount, "grossAmount");
        references = references == null ? References.NONE : references;
        requireText(buyerName, "buyerName");
        Objects.requireNonNull(buyerAddress, "buyerAddress must not be null");

        Totals expected = Totals.calculate(hours, hourlyRate, vatRate);
        requireEqual(netAmount, expected.netAmount(), "netAmount", "hours × hourlyRate");
        requireEqual(vatAmount, expected.vatAmount(), "vatAmount", "netAmount × vatRate / 100");
        requireEqual(grossAmount, netAmount.add(vatAmount), "grossAmount", "netAmount + vatAmount");
    }

    /** Whether this is a cancellation (type code 384). */
    public boolean isCancellation() {
        return InvoiceType.CANCELLATION.typeCode().equals(typeCode);
    }

    private static void requireTwoDecimals(BigDecimal amount, String name) {
        Objects.requireNonNull(amount, name + " must not be null");
        if (amount.scale() != AMOUNT_SCALE) {
            throw new IllegalArgumentException(name + " must have exactly two decimals: " + amount.toPlainString());
        }
    }

    private static void requireEqual(BigDecimal actual, BigDecimal expected, String name, String rule) {
        if (actual.compareTo(expected) != 0) {
            throw new IllegalArgumentException(name + " must be " + rule + " = " + expected.toPlainString()
                    + ", but is " + actual.toPlainString());
        }
    }
}
