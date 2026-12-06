package de.steffendingel.einvoicegenerator.api;

/**
 * The format of an e-invoice document. Names the format only; version and profile are details of the layers.
 */
public enum DocumentFormat {

    /** UN/CEFACT Cross Industry Invoice (CII) XML according to EN 16931. */
    CII,

    /** ZUGFeRD: a PDF/A-3 invoice with embedded CII XML. */
    ZUGFERD
}
