package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.requirePositive;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireTwoDecimals;
import static de.steffendingel.einvoicegenerator.api.Checks.requireVatRate;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * The single line item of an invoice, with all inputs of the calculation (see {@link Totals#calculate}).
 *
 * <p>Quantity and unit price are normalized to two decimals, the VAT rate loses its trailing zeros, so that
 * {@code equals} does not depend on the scale; a value with more decimals is rejected, so that the value in the
 * XML is exactly the one shown in the PDF.
 *
 * @param text      item name (BT-153)
 * @param quantity  invoiced quantity (BT-129), not 0, at most two decimals; positive for an invoice, negative for a
 *                  cancellation (checked by {@link Invoice})
 * @param unit      unit of the quantity (BT-130)
 * @param unitPrice net price per unit (BT-146), positive, at most two decimals
 * @param vatRate   VAT rate in percent (BT-152), greater than 0 and less than 100, at most two decimals
 */
public record LineItem(String text, BigDecimal quantity, Unit unit, BigDecimal unitPrice, BigDecimal vatRate) {

    public LineItem {
        requireText(text, "text");
        quantity = requireTwoDecimals(quantity, "quantity");
        if (quantity.signum() == 0) {
            throw new IllegalArgumentException("quantity must not be 0");
        }
        Objects.requireNonNull(unit, "unit must not be null");
        requirePositive(unitPrice, "unitPrice");
        unitPrice = requireTwoDecimals(unitPrice, "unitPrice");
        vatRate = requireVatRate(vatRate, "vatRate");
    }
}
