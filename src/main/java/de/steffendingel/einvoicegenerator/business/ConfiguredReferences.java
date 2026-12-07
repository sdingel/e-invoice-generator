package de.steffendingel.einvoicegenerator.business;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;

/**
 * The references configured for a customer, as defaults for the dialog: some receiving systems need them to
 * assign an invoice, e.g. to an order. None of them is mandatory in EN 16931. Free text without format checks;
 * a missing or blank value is {@code null}. A value may be {@link #ASK}.
 *
 * <p>The dialog asks every configured reference; the answers are the
 * {@link de.steffendingel.einvoicegenerator.api.References} of the invoice.
 *
 * @param contract       contract reference (BT-12), e.g. "Vertrag vom 15.01.2026"
 * @param orderNumber    the buyer's order number (BT-13)
 * @param buyerReference reference of the buyer (BT-10), e.g. a cost centre or an internal ID
 * @param supplierNumber the seller's supplier number at the buyer (BT-29)
 */
public record ConfiguredReferences(String contract, String orderNumber, String buyerReference, String supplierNumber) {

    /** Configured value meaning "ask in the dialog, without a default value". */
    public static final String ASK = "<ask>";

    /** No references. */
    public static final ConfiguredReferences NONE = new ConfiguredReferences(null, null, null, null);

    public ConfiguredReferences {
        contract = optionalText(contract);
        orderNumber = optionalText(orderNumber);
        buyerReference = optionalText(buyerReference);
        supplierNumber = optionalText(supplierNumber);
    }

    /** Whether one of the values is {@link #ASK}, i.e. not yet answered. */
    public boolean containsAsk() {
        return ASK.equals(contract) || ASK.equals(orderNumber) || ASK.equals(buyerReference)
                || ASK.equals(supplierNumber);
    }
}
