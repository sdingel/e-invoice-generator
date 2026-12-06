package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;

/**
 * References that some receiving systems need to assign an invoice, e.g. to an order. None of them is
 * mandatory in EN 16931. Free text without format checks; values are trimmed, a missing or blank value is
 * {@code null}.
 *
 * @param contract       contract reference (BT-12), e.g. "Vertrag vom 15.01.2026"
 * @param orderNumber    the buyer's order number (BT-13)
 * @param buyerReference reference of the buyer (BT-10), e.g. a cost centre or an internal ID
 * @param supplierNumber the seller's supplier number at the buyer (BT-29)
 */
public record References(String contract, String orderNumber, String buyerReference, String supplierNumber) {

    /** No references. */
    public static final References NONE = new References(null, null, null, null);

    public References {
        contract = trimmed(contract);
        orderNumber = trimmed(orderNumber);
        buyerReference = trimmed(buyerReference);
        supplierNumber = trimmed(supplierNumber);
    }

    private static String trimmed(String value) {
        return value == null ? null : optionalText(value.trim());
    }
}
