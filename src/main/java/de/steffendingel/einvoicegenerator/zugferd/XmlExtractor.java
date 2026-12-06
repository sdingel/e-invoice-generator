package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Extracts the XML from a ZUGFeRD invoice with PDFBox, for reading. Strict: the PDF must contain exactly one embedded
 * file {@value #FILE_NAME}; older names such as {@code zugferd-invoice.xml} or {@code xrechnung.xml} are not
 * accepted. Everything else in the PDF (pages, XMP metadata, other embedded files) is ignored.
 */
final class XmlExtractor {

    /** The name of the embedded XML since ZUGFeRD 2.1 and Factur-X. */
    static final String FILE_NAME = "factur-x.xml";

    /**
     * Extracts the embedded XML.
     *
     * @param pdf the ZUGFeRD invoice
     * @return the content of the embedded {@value #FILE_NAME}, unchanged
     * @throws InvoiceValidationException if the PDF cannot be read or does not contain exactly one {@value #FILE_NAME}
     */
    byte[] extract(byte[] pdf) throws InvoiceValidationException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        try (PDDocument document = Loader.loadPDF(pdf)) {
            List<String> names = new ArrayList<>();
            List<PDComplexFileSpecification> xml = new ArrayList<>();
            PDDocumentNameDictionary dictionary = document.getDocumentCatalog().getNames();
            if (dictionary != null && dictionary.getEmbeddedFiles() != null) {
                collect(dictionary.getEmbeddedFiles(), names, xml);
            }
            if (xml.isEmpty()) {
                throw new InvoiceValidationException("the PDF contains no embedded " + FILE_NAME
                        + (names.isEmpty() ? " (no embedded files at all)" : " (embedded files: "
                        + String.join(", ", names) + ")"));
            }
            if (xml.size() > 1) {
                throw new InvoiceValidationException("the PDF contains more than one embedded " + FILE_NAME);
            }
            PDEmbeddedFile file = xml.get(0).getEmbeddedFile();
            if (file == null) {
                throw new InvoiceValidationException("the embedded " + FILE_NAME + " has no content");
            }
            return file.toByteArray();
        } catch (InvalidPasswordException e) {
            throw new InvoiceValidationException("the PDF is password-protected", e);
        } catch (IOException e) {
            throw new InvoiceValidationException("not a readable PDF: " + e.getMessage(), e);
        }
    }

    /** Walks the name tree of the embedded files, which may be split into kids. */
    private static void collect(PDNameTreeNode<PDComplexFileSpecification> node, List<String> names,
                                List<PDComplexFileSpecification> xml) throws IOException {
        Map<String, PDComplexFileSpecification> entries = node.getNames();
        if (entries != null) {
            for (Map.Entry<String, PDComplexFileSpecification> entry : entries.entrySet()) {
                names.add(entry.getKey());
                if (FILE_NAME.equals(entry.getKey())) {
                    xml.add(entry.getValue());
                }
            }
        }
        if (node.getKids() != null) {
            for (PDNameTreeNode<PDComplexFileSpecification> kid : node.getKids()) {
                collect(kid, names, xml);
            }
        }
    }
}
