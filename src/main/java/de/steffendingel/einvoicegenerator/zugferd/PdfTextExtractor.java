package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;

/**
 * Extracts the text of a PDF, e.g. of a timesheet, so that the dialog can check its content. An interface, so that
 * the dialog can be tested with a stand-in; {@link PdfBoxTextExtractor} is the implementation. PDFBox may only be
 * used in the ZUGFeRD layer.
 */
@FunctionalInterface
public interface PdfTextExtractor {

    /**
     * Extracts the text of all pages.
     *
     * @param pdf the content of the PDF file
     * @return the text, as the PDF contains it (not normalized); empty if it has none, e.g. a scan
     * @throws InvoiceValidationException if the PDF cannot be read, e.g. damaged or password-protected
     */
    String extractText(byte[] pdf) throws InvoiceValidationException;
}
