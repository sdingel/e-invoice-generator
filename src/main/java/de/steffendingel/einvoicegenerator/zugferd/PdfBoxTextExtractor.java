package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.IOException;
import java.util.Objects;

/** {@link PdfTextExtractor} with PDFBox. */
public final class PdfBoxTextExtractor implements PdfTextExtractor {

    @Override
    public String extractText(byte[] pdf) throws InvoiceValidationException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        } catch (InvalidPasswordException e) {
            throw new InvoiceValidationException("the PDF is password-protected", e);
        } catch (IOException e) {
            throw new InvoiceValidationException("the PDF cannot be read: " + e.getMessage(), e);
        } catch (RuntimeException e) { // PDFBox throws these for some damaged files, too (#105)
            throw new InvoiceValidationException("the PDF cannot be read: " + e, e);
        }
    }
}
