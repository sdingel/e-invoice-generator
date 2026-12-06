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

    /**
     * An invoice that cannot be processed.
     *
     * @param message the problem; when writing, all findings, one per line
     */
    public InvoiceValidationException(String message) {
        super(message);
    }

    /**
     * An invoice that cannot be processed, revealed by another exception.
     *
     * @param message the problem
     * @param cause   the exception that revealed it, e.g. of an XML parser
     */
    public InvoiceValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
