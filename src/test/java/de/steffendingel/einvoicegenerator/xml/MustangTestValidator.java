package de.steffendingel.einvoicegenerator.xml;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.mustangproject.validator.ZUGFeRDValidator;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * The Mustang validator for tests of a single layer, e.g. the XML layer, which must not depend on the ZUGFeRD layer
 * (that runs Mustang's validator itself). Like the ZUGFeRD layer, it reports errors and warnings and ignores notices.
 */
public final class MustangTestValidator {

    private MustangTestValidator() {
    }

    /**
     * Validates a CII XML or a ZUGFeRD PDF.
     *
     * @param content  the XML or the PDF
     * @param fileName the name of the file; Mustang decides by its extension whether it gets XML or a PDF
     * @return the errors and warnings ("error: …", "warning: …"); empty if valid
     */
    public static List<String> problems(byte[] content, String fileName) throws Exception {
        ZUGFeRDValidator validator = new ZUGFeRDValidator();
        String report = validator.validate(content, fileName);
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(report)));
        List<String> problems = new ArrayList<>();
        for (String type : List.of("error", "warning")) {
            NodeList elements = document.getElementsByTagName(type);
            for (int i = 0; i < elements.getLength(); i++) {
                problems.add(type + ": " + ((Element) elements.item(i)).getTextContent().replaceAll("\\s+", " ").trim());
            }
        }
        if (problems.isEmpty() && !validator.wasCompletelyValid()) {
            problems.add("error: invalid without details");
        }
        return problems.stream().distinct().toList();
    }
}
