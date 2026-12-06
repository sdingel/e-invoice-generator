package de.steffendingel.einvoicegenerator.api;

/**
 * Writes an {@link Invoice} into a document of a {@link InvoiceFormat} and reads it back. The interface between
 * the layers: the XML layer supports {@link InvoiceFormat#CII}, the ZUGFeRD layer additionally
 * {@link InvoiceFormat#ZUGFERD}.
 *
 * <p>The XML is determined by the invoice alone; the configuration of an implementation (given to its
 * constructor) is layout only. An implementation does no file I/O in these methods: template, logo and fonts are
 * loaded in its constructor, so that a missing file is noticed at start-up. An unexpected internal
 * {@link java.io.IOException} is thrown as an {@link java.io.UncheckedIOException}.
 */
public interface InvoiceCodec {

    /**
     * Writes the invoice in the given format.
     *
     * @param invoiceWithFormat the invoice and the format to write
     * @return the complete document, e.g. the CII XML or the ZUGFeRD PDF
     * @throws InvoiceValidationException if the document fails its validation (e.g. an attachment that is not a
     *                                    usable PDF); the message lists all findings, one per line
     * @throws IllegalArgumentException   if the implementation does not support the format
     */
    byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException;

    /**
     * Reads an invoice and detects its format.
     *
     * @param input the complete document
     * @return the invoice and the detected format
     * @throws InvoiceValidationException if the input is not an invoice in a supported format that this tool can
     *                                    have written; the message names the first violation
     */
    InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException;
}
