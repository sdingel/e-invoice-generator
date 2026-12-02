package de.steffendingel.einvoicegenerator.einvoice;

import de.steffendingel.einvoicegenerator.model.Address;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.InvoiceType;
import de.steffendingel.einvoicegenerator.model.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.mustangproject.CalculatedInvoice;
import org.mustangproject.ReferencedDocument;
import org.mustangproject.TradeParty;
import org.mustangproject.ZUGFeRD.IZUGFeRDExportableItem;
import org.mustangproject.ZUGFeRD.ZUGFeRDInvoiceImporter;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXParseException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

/**
 * Reads a stored e-invoice with Mustang ({@link ZUGFeRDInvoiceImporter}).
 *
 * <p>Mustang parses the dates inconsistently: the invoice date with a new formatter in the current default
 * time zone, the billing period with the per-thread formatter that is also used for writing (see
 * {@link Zugferd#date}), both as midnight. If the default zone changes in between, some dates shift by a day
 * and others do not, and a date that cannot be parsed silently becomes {@code null}. The dates are therefore
 * read directly from the XML (format 102, {@code yyyyMMdd}) as {@link LocalDate}, without any time zone;
 * everything else comes from Mustang.
 *
 * <p>Only e-invoices that fit the invoices of this tool are accepted: CII XML with type code 380, no preceding
 * invoice and positive hours (an invoice) or with type code 384, exactly one preceding invoice (BT-25, BT-26) and
 * negative hours (a cancellation), exactly one line item in hours, exactly one VAT category S, no rounding or
 * prepaid amount. Mustang's own check of the totals stays on, and {@link StoredInvoice} checks
 * the calculation rules of the tool.
 */
public final class ZugferdInvoiceReader implements EInvoiceReader {

    private static final String UNIT_HOUR = "HUR";
    private static final String STANDARD_RATE = "S";
    private static final String DATE_FORMAT_102 = "102";
    private static final DateTimeFormatter DATE_102 =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private static final Map<String, String> NAMESPACES = Map.of(
            "rsm", "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100",
            "ram", "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100",
            "udt", "urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100",
            "qdt", "urn:un:unece:uncefact:data:standard:QualifiedDataType:100");

    private static final String DOCUMENT = "/rsm:CrossIndustryInvoice/rsm:ExchangedDocument";
    private static final String SETTLEMENT =
            "/rsm:CrossIndustryInvoice/rsm:SupplyChainTradeTransaction/ram:ApplicableHeaderTradeSettlement";

    @Override
    public StoredInvoice read(byte[] eInvoice) throws IOException {
        Objects.requireNonNull(eInvoice, "eInvoice must not be null");
        checkPdf(eInvoice);
        ZUGFeRDInvoiceImporter importer;
        try {
            importer = new ZUGFeRDInvoiceImporter(new ByteArrayInputStream(eInvoice));
        } catch (RuntimeException e) {
            throw new IOException("cannot read the e-invoice: " + e.getMessage(), e);
        }
        String xml = importer.getUTF8();
        if (xml == null) {
            throw new IOException("the PDF contains no e-invoice XML");
        }
        Document document = parse(xml);
        CalculatedInvoice invoice = new CalculatedInvoice();
        try {
            importer.extractInto(invoice);
        } catch (XPathExpressionException | java.text.ParseException | RuntimeException e) {
            // e.g. an ArithmeticException if the totals in the XML do not match the line items
            throw new IOException("cannot read the e-invoice XML: " + e.getMessage(), e);
        }
        try {
            return toStoredInvoice(invoice, new Xml(document));
        } catch (IllegalArgumentException e) {
            throw new IOException("the e-invoice does not fit the invoices of this tool: " + e.getMessage(), e);
        }
    }

    /** Mustang ignores a damaged PDF and takes any other content for XML, so this is checked first. */
    private static void checkPdf(byte[] eInvoice) throws IOException {
        if (eInvoice.length < 4 || !new String(eInvoice, 0, 4, StandardCharsets.US_ASCII).equals("%PDF")) {
            throw new IOException("the e-invoice is not a PDF file");
        }
        try (PDDocument ignored = Loader.loadPDF(eInvoice)) {
            // only checks that the PDF can be read
        } catch (IOException e) {
            throw new IOException("cannot read the PDF: " + e.getMessage(), e);
        }
    }

    private static Document parse(String xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            // The default handler also prints every error to stderr ("[Fatal Error] ..."); the exception is enough
            builder.setErrorHandler(new ErrorHandler() {
                @Override
                public void warning(SAXParseException e) {
                    // not a reason to reject the XML
                }

                @Override
                public void error(SAXParseException e) throws SAXParseException {
                    throw e;
                }

                @Override
                public void fatalError(SAXParseException e) throws SAXParseException {
                    throw e;
                }
            });
            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new IOException("cannot parse the e-invoice XML: " + e.getMessage(), e);
        }
    }

    private static StoredInvoice toStoredInvoice(CalculatedInvoice invoice, Xml xml) throws IOException {
        if (!xml.exists("/rsm:CrossIndustryInvoice")) {
            throw new IllegalArgumentException("the XML is not a CII invoice (UN/CEFACT CrossIndustryInvoice)");
        }
        String typeCode = invoice.getDocumentCode();
        InvoiceType type = InvoiceType.ofTypeCode(typeCode).orElseThrow(() -> new IllegalArgumentException(
                "type code " + typeCode + " instead of " + InvoiceType.INVOICE.typeCode() + " (invoice) or "
                        + InvoiceType.CANCELLATION.typeCode() + " (cancellation)"));
        PrecedingInvoice precedingInvoice = precedingInvoice(invoice, xml, type);
        checkStructure(invoice, xml);

        IZUGFeRDExportableItem item = invoice.getZFItems()[0];
        BigDecimal hours = normalized(item.getQuantity());
        BigDecimal hourlyRate = normalized(item.getPrice());
        if (type == InvoiceType.INVOICE && hours.signum() <= 0) {
            throw new IllegalArgumentException("the hours of an invoice must be greater than 0: "
                    + hours.toPlainString());
        }
        if (type == InvoiceType.CANCELLATION && hours.signum() >= 0) {
            throw new IllegalArgumentException("the hours of a cancellation must be less than 0: "
                    + hours.toPlainString());
        }
        if (hourlyRate.scale() > 2) {
            throw new IllegalArgumentException("the hourly rate must have at most two decimals: "
                    + hourlyRate.toPlainString());
        }
        TradeParty buyer = invoice.getRecipient();
        return new StoredInvoice(typeCode, invoice.getNumber(),
                xml.date(DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString", "invoice date (BT-2)"),
                new BillingPeriod(
                        xml.date(SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:StartDateTime/udt:DateTimeString",
                                "period start (BT-73)"),
                        xml.date(SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:EndDateTime/udt:DateTimeString",
                                "period end (BT-74)")),
                hours, hourlyRate, normalized(item.getProduct().getVATPercent()), invoice.getCurrency(),
                invoice.getTaxBasis(), invoice.getVATtotal(), invoice.getGrandTotal(),
                new References(id(invoice.getContractReferencedDocument()),
                        id(invoice.getBuyerOrderReferencedDocument()), invoice.getReferenceNumber(),
                        invoice.getSender() == null ? null : invoice.getSender().getID()),
                buyer == null ? null : buyer.getName(),
                buyer == null ? null : new Address(buyer.getStreet(), buyer.getZIP(), buyer.getLocation(),
                        buyer.getCountry()),
                precedingInvoice);
    }

    /** Exactly one for a cancellation, none for an invoice. */
    private static PrecedingInvoice precedingInvoice(CalculatedInvoice invoice, Xml xml, InvoiceType type)
            throws IOException {
        List<ReferencedDocument> documents = invoice.getInvoiceReferencedDocuments() == null
                ? List.of() : invoice.getInvoiceReferencedDocuments();
        if (type == InvoiceType.INVOICE) {
            if (!documents.isEmpty()) {
                throw new IllegalArgumentException("an invoice (type code " + type.typeCode()
                        + ") must not refer to a preceding invoice (BT-25)");
            }
            return null;
        }
        if (documents.size() != 1 || xml.count(SETTLEMENT + "/ram:InvoiceReferencedDocument") != 1) {
            throw new IllegalArgumentException("a cancellation (type code " + type.typeCode()
                    + ") must refer to exactly one preceding invoice (BT-25), not " + documents.size());
        }
        String number = documents.get(0).getIssuerAssignedID();
        if (number == null || number.isBlank()) {
            throw new IllegalArgumentException("the number of the preceding invoice (BT-25) is missing");
        }
        return new PrecedingInvoice(number, xml.date(SETTLEMENT + "/ram:InvoiceReferencedDocument"
                + "/ram:FormattedIssueDateTime/qdt:DateTimeString", "date of the preceding invoice (BT-26)"));
    }

    /** The structure of the invoices that the tool writes (see {@link ZugferdXmlGenerator}). */
    private static void checkStructure(CalculatedInvoice invoice, Xml xml) throws IOException {
        IZUGFeRDExportableItem[] items = invoice.getZFItems();
        if (items == null || items.length != 1) {
            throw new IllegalArgumentException((items == null ? 0 : items.length) + " line items instead of one");
        }
        IZUGFeRDExportableItem item = items[0];
        if (item.getProduct() == null || !UNIT_HOUR.equals(item.getProduct().getUnit())) {
            throw new IllegalArgumentException("the line item is not in hours (unit " + UNIT_HOUR + "): "
                    + (item.getProduct() == null ? null : item.getProduct().getUnit()));
        }
        if (item.getQuantity() == null || item.getPrice() == null || item.getProduct().getVATPercent() == null) {
            throw new IllegalArgumentException("the line item has no quantity, price or VAT rate");
        }
        if (item.getBasisQuantity() != null && item.getBasisQuantity().compareTo(BigDecimal.ONE) != 0) {
            throw new IllegalArgumentException("the price is not per hour (base quantity "
                    + item.getBasisQuantity().toPlainString() + ")");
        }
        if (xml.count(SETTLEMENT + "/ram:ApplicableTradeTax") != 1
                || xml.count("//ram:ApplicableTradeTax[ram:CategoryCode != '" + STANDARD_RATE + "']") != 0) {
            throw new IllegalArgumentException("not exactly one VAT category " + STANDARD_RATE);
        }
        if (isNonZero(invoice.getRoundingAmount())) {
            throw new IllegalArgumentException("it contains a rounding amount: " + invoice.getRoundingAmount());
        }
        if (isNonZero(invoice.getTotalPrepaidAmount())
                || invoice.getDuePayable() == null || invoice.getGrandTotal() == null
                || invoice.getDuePayable().compareTo(invoice.getGrandTotal()) != 0) {
            throw new IllegalArgumentException("the amount due is not the gross amount (prepaid amount "
                    + invoice.getTotalPrepaidAmount() + ")");
        }
    }

    private static boolean isNonZero(BigDecimal amount) {
        return amount != null && amount.signum() != 0;
    }

    /** Without trailing zeros: the XML has four decimals for quantity and price (e.g. 95.0000). */
    private static BigDecimal normalized(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static String id(ReferencedDocument document) {
        return document == null ? null : document.getIssuerAssignedID();
    }

    /** XPath on the CII XML with the usual namespace prefixes. */
    private static final class Xml {

        private final Document document;
        private final XPath xpath;

        Xml(Document document) {
            this.document = document;
            this.xpath = XPathFactory.newInstance().newXPath();
            xpath.setNamespaceContext(new NamespaceContext() {
                @Override
                public String getNamespaceURI(String prefix) {
                    return NAMESPACES.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
                }

                @Override
                public String getPrefix(String namespaceURI) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public Iterator<String> getPrefixes(String namespaceURI) {
                    throw new UnsupportedOperationException();
                }
            });
        }

        boolean exists(String path) throws IOException {
            return count(path) > 0;
        }

        int count(String path) throws IOException {
            try {
                return ((Number) xpath.evaluate("count(" + path + ")", document, XPathConstants.NUMBER)).intValue();
            } catch (XPathExpressionException e) {
                throw new IOException("cannot evaluate " + path + ": " + e.getMessage(), e);
            }
        }

        /** The date in the {@code DateTimeString} element at the path, in format 102. */
        LocalDate date(String path, String name) throws IOException {
            Node node;
            try {
                node = (Node) xpath.evaluate(path, document, XPathConstants.NODE);
            } catch (XPathExpressionException e) {
                throw new IOException("cannot evaluate " + path + ": " + e.getMessage(), e);
            }
            if (node == null) {
                throw new IllegalArgumentException("the " + name + " is missing");
            }
            String format = ((Element) node).getAttribute("format");
            String text = node.getTextContent().trim();
            if (!DATE_FORMAT_102.equals(format)) {
                throw new IllegalArgumentException("the " + name + " is not in format " + DATE_FORMAT_102
                        + " (yyyyMMdd): format \"" + format + "\", " + text);
            }
            try {
                return LocalDate.parse(text, DATE_102);
            } catch (DateTimeParseException e) {
                throw new IllegalArgumentException("the " + name + " is not a valid date: " + text, e);
            }
        }
    }
}
