package de.steffendingel.einvoicegenerator.numbering;

import java.io.IOException;

/**
 * Invoice numbers: the next number is taken when an invoice is built and marked as used after it was stored.
 */
public interface InvoiceNumberSource {

    /** Next free number, without reserving it. */
    String peekNext() throws IOException;

    /**
     * Marks the number as used, so that {@link #peekNext()} returns the following one.
     *
     * @throws IOException if the number is not the expected next number (e.g. another invoice was
     *                     created in the meantime) or the change cannot be saved
     */
    void markUsed(String number) throws IOException;
}
