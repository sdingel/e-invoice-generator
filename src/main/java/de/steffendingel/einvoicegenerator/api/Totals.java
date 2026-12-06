package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.requireTwoDecimals;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * The totals of an invoice, normalized to two decimals; a value with more decimals is rejected.
 *
 * <p>The calculation rule ({@link #calculate}) exists only here: net = quantity × unit price, VAT = net × VAT rate
 * / 100, each rounded half up to two decimals, gross = net + VAT. Rounding half up is symmetric, so a cancellation
 * (negative quantity) has exactly the negated amounts of its original.
 *
 * @param netAmount   net amount (BT-109); with the single line item also the line net amount (BT-131) and the sum
 *                    of the line net amounts (BT-106)
 * @param vatAmount   VAT (BT-110)
 * @param grossAmount total with VAT (BT-112), net + VAT
 */
public record Totals(BigDecimal netAmount, BigDecimal vatAmount, BigDecimal grossAmount) {

    private static final int DECIMALS = 2;

    public Totals {
        netAmount = requireTwoDecimals(netAmount, "netAmount");
        vatAmount = requireTwoDecimals(vatAmount, "vatAmount");
        grossAmount = requireTwoDecimals(grossAmount, "grossAmount");
        if (netAmount.add(vatAmount).compareTo(grossAmount) != 0) {
            throw new IllegalArgumentException("grossAmount must be netAmount + vatAmount = "
                    + netAmount.add(vatAmount).toPlainString() + ", but is " + grossAmount.toPlainString());
        }
    }

    /**
     * The totals of a line item.
     *
     * @param item the line item with quantity, unit price and VAT rate
     * @return net, VAT and gross amount according to the calculation rule
     */
    public static Totals calculate(LineItem item) {
        Objects.requireNonNull(item, "item must not be null");
        return calculate(item.quantity(), item.unitPrice(), item.vatRate());
    }

    /**
     * The totals of a quantity at a unit price and VAT rate.
     *
     * @param quantity  quantity, negative for a cancellation
     * @param unitPrice net price per unit
     * @param vatRate   VAT rate in percent, e.g. 19
     * @return net, VAT and gross amount according to the calculation rule
     */
    public static Totals calculate(BigDecimal quantity, BigDecimal unitPrice, BigDecimal vatRate) {
        Objects.requireNonNull(quantity, "quantity must not be null");
        Objects.requireNonNull(unitPrice, "unitPrice must not be null");
        Objects.requireNonNull(vatRate, "vatRate must not be null");
        BigDecimal net = round(quantity.multiply(unitPrice));
        BigDecimal vat = round(net.multiply(vatRate).movePointLeft(2));
        return new Totals(net, vat, net.add(vat));
    }

    private static BigDecimal round(BigDecimal amount) {
        return amount.setScale(DECIMALS, RoundingMode.HALF_UP);
    }
}
