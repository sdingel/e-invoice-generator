package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;

/**
 * References that some receiving systems need to assign an invoice, e.g. to an order. None of them is
 * mandatory in EN 16931. Free text without format checks; values are trimmed, a missing or blank value is
 * {@code null}.
 *
 * <p>In {@link Customer} these are the configured values, which may be {@link #ASK}; in
 * {@link InvoiceRequest} and {@link Invoice} they are the values actually used on the invoice.
 *
 * @param contract       contract reference (BT-12), e.g. "Vertrag vom 15.01.2026"
 * @param orderNumber    the buyer's order number (BT-13)
 * @param buyerReference reference of the buyer (BT-10), e.g. a cost centre or an internal ID
 * @param supplierNumber the seller's supplier number at the buyer (BT-29)
 */
public record References(String contract, String orderNumber, String buyerReference, String supplierNumber) {

    /** Configured value meaning "ask in the dialog, without a default value". */
    public static final String ASK = "<ask>";

    /** No references. */
    public static final References NONE = new References(null, null, null, null);

    public References {
        contract = trimmed(contract);
        orderNumber = trimmed(orderNumber);
        buyerReference = trimmed(buyerReference);
        supplierNumber = trimmed(supplierNumber);
    }

    /** Whether one of the values is {@link #ASK}, i.e. not yet answered. */
    public boolean containsAsk() {
        return ASK.equals(contract) || ASK.equals(orderNumber) || ASK.equals(buyerReference)
                || ASK.equals(supplierNumber);
    }

    /** The references used on an invoice: {@link #NONE} for {@code null}, never {@link #ASK}. */
    static References requireAnswered(References references) {
        if (references == null) {
            return NONE;
        }
        if (references.containsAsk()) {
            throw new IllegalArgumentException("references must not contain " + ASK + ": " + references);
        }
        return references;
    }

    private static String trimmed(String value) {
        return value == null ? null : optionalText(value.trim());
    }
}
