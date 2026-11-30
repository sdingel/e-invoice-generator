package de.steffendingel.einvoicegenerator.einvoice;

import de.steffendingel.einvoicegenerator.model.StoredInvoice;

import java.io.IOException;

/**
 * Reads the data of a stored e-invoice back from its embedded XML, e.g. to cancel it. Not one of the steps
 * ① to ⑪; the e-invoice is not validated again, it was validated when it was created (step ⑨).
 */
public interface EInvoiceReader {

    /**
     * @param eInvoice the hybrid e-invoice (PDF with embedded XML), as stored by the tool
     * @throws IOException if the file is not a readable PDF, contains no e-invoice XML, or the XML does not fit
     *                     the invoices of this tool (e.g. more than one line item, inconsistent amounts)
     */
    StoredInvoice read(byte[] eInvoice) throws IOException;
}
