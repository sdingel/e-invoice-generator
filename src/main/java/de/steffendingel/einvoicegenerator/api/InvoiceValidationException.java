package de.steffendingel.einvoicegenerator.api;

/**
 * An invoice cannot be processed: the input of {@link InvoiceCodec#readInvoice} is not a readable invoice, or the
 * document written by {@link InvoiceCodec#writeInvoice} failed its validation (e.g. an attachment that is not a
 * usable PDF).
 *
 * <p>The message describes the problem; reading stops at the first one, writing lists all findings of the
 * validators, one per line. It does not name a file; the caller adds it.
 */
public class InvoiceValidationException extends Exception {

    private static final long serialVersionUID = 1L;

    public InvoiceValidationException(String message) {
        super(message);
    }

    public InvoiceValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
