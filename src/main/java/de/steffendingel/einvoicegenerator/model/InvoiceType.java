package de.steffendingel.einvoicegenerator.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * The kinds of documents the tool creates, with their invoice type code (BT-3, UNTDID 1001).
 */
public enum InvoiceType {

    /** A normal invoice: commercial invoice (380) with positive amounts. */
    INVOICE("380"),

    /**
     * A full cancellation ("Stornorechnung") of an earlier invoice: corrected invoice (384) with the negated
     * amounts of the original and a reference to it (BT-25, BT-26). Not a credit note (381), which viewers show
     * as "Gutschrift" (see {@code docs/architecture.md}).
     */
    CANCELLATION("384");

    private final String typeCode;

    InvoiceType(String typeCode) {
        this.typeCode = typeCode;
    }

    /** The invoice type code (BT-3), e.g. "380". */
    public String typeCode() {
        return typeCode;
    }

    /** The type with this invoice type code, or empty for a code the tool does not create. */
    public static Optional<InvoiceType> ofTypeCode(String typeCode) {
        return Arrays.stream(values()).filter(type -> type.typeCode.equals(typeCode)).findFirst();
    }
}
