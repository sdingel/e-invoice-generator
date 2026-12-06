package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;

import org.mustangproject.validator.ZUGFeRDValidator;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Step 4 of writing a ZUGFeRD invoice: validates the finished invoice with Mustang's validator, which checks PDF/A
 * (veraPDF), the embedding (XMP metadata, relationship of the attachment), the XML schema and the business rules of
 * EN 16931 (Schematron).
 *
 * <p>Errors and warnings are findings; notices (e.g. rules that only apply to XRechnung) are ignored.
 */
final class ZugferdValidator {

    /**
     * Validates the ZUGFeRD invoice.
     *
     * @param pdf the ZUGFeRD invoice
     * @throws InvoiceValidationException with all errors and warnings, one per line
     */
    void validate(byte[] pdf) throws InvoiceValidationException {
        List<String> problems = problems(pdf);
        if (!problems.isEmpty()) {
            throw new InvoiceValidationException(String.join("\n", problems));
        }
    }

    /**
     * The errors and warnings of the validator, e.g. "error: ... [ID BR-CO-15] ..."; empty if the invoice is valid.
     *
     * @throws InvoiceValidationException if the validator fails
     */
    List<String> problems(byte[] pdf) throws InvoiceValidationException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        ZUGFeRDValidator validator = new ZUGFeRDValidator();
        String report;
        try {
            // The validator decides by the file name whether it gets a PDF or an XML file
            report = validator.validate(pdf, "invoice.pdf");
        } catch (RuntimeException e) {
            throw new InvoiceValidationException("the validation of the ZUGFeRD invoice failed: " + e.getMessage(), e);
        }
        List<String> problems = problemsOf(report);
        if (problems.isEmpty() && !validator.wasCompletelyValid()) {
            return List.of("the validator reports the ZUGFeRD invoice as invalid without details");
        }
        return problems;
    }

    /** Collects the texts of all {@code <error>} and {@code <warning>} elements of the report. */
    private static List<String> problemsOf(String report) throws InvoiceValidationException {
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(report)));
        } catch (Exception e) {
            throw new InvoiceValidationException("cannot read the validation report: " + e.getMessage(), e);
        }
        List<String> problems = new ArrayList<>();
        for (String type : List.of("error", "warning")) {
            NodeList elements = document.getElementsByTagName(type);
            for (int i = 0; i < elements.getLength(); i++) {
                String text = ((Element) elements.item(i)).getTextContent().replaceAll("\\s+", " ").trim();
                problems.add(type + ": " + (text.isEmpty() ? "(no description)" : text));
            }
        }
        return problems.stream().distinct().toList();
    }
}
