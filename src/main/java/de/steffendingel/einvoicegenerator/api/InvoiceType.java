package de.steffendingel.einvoicegenerator.api;

/**
 * The kinds of documents the tool creates. The invoice type codes (BT-3) are a detail of the XML layer.
 */
public enum InvoiceType {

    /**
     * A normal invoice with positive amounts. A replacement invoice, created after a cancellation, is a normal
     * invoice too; it also refers to the cancelled invoice (BT-25, BT-26) and has a text about it (BT-22).
     */
    INVOICE,

    /**
     * A full cancellation ("Stornorechnung") of an earlier invoice, with the negated quantity and amounts of the
     * original and a reference to it (BT-25, BT-26).
     */
    CANCELLATION
}
