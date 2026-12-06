package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;

import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.xmpbox.XMPMetadata;
import org.apache.xmpbox.schema.DublinCoreSchema;
import org.mustangproject.ZUGFeRD.PDFAConformanceLevel;
import org.mustangproject.ZUGFeRD.Profile;
import org.mustangproject.ZUGFeRD.Profiles;
import org.mustangproject.ZUGFeRD.ZUGFeRDExporterFromA3;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Calendar;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;

/**
 * Step 3 of writing a ZUGFeRD invoice: gets the CII XML from the delegate and embeds it with Mustang as
 * {@code factur-x.xml} into the PDF/A-3 document, together with the ZUGFeRD and PDF/A metadata.
 *
 * <p><b>Profile:</b> the layer writes the ZUGFeRD profile EN 16931, a fixed value. The delegate must therefore write
 * exactly the specification identifier of EN 16931 (BT-24); Mustang neither checks this when embedding nor does its
 * validator notice a mismatch between the profile in the XMP metadata and the XML, so it is checked here.
 *
 * <p><b>Metadata:</b> producer and creator come from the configuration; the creator is also the XMP creator tool.
 * Title, author and subject come from the document information that the template wrote and are repeated in the XMP
 * metadata (see {@link DocumentInformationExporter}).
 */
final class XmlEmbedder {

    /** The specification identifier (BT-24) of EN 16931, the ZUGFeRD profile EN 16931 ("Comfort"). */
    static final String SPECIFICATION_IDENTIFIER = "urn:cen.eu:en16931:2017";

    /** The ZUGFeRD profile EN 16931, which matches {@link #SPECIFICATION_IDENTIFIER}. */
    private static final Profile PROFILE = Profiles.getByName("EN16931");

    private static final String MUSTANG_POM_PROPERTIES = "/META-INF/maven/org.mustangproject/library/pom.properties";

    private static final Map<String, String> NAMESPACES = Map.of(
            "rsm", "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100",
            "ram", "urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100");

    private static final String SPECIFICATION_IDENTIFIER_PATH = "/rsm:CrossIndustryInvoice/rsm:ExchangedDocumentContext"
            + "/ram:GuidelineSpecifiedDocumentContextParameter/ram:ID";

    private final InvoiceCodec delegate;
    private final String producer;
    private final String creator;
    private final String mustangVersion;

    /**
     * @param delegate writes the CII XML
     * @param producer the producer of the PDF
     * @param creator  the creator of the PDF, also the XMP creator tool
     * @throws IOException if the version of Mustang cannot be read (see {@link DocumentInformationExporter})
     */
    XmlEmbedder(InvoiceCodec delegate, String producer, String creator) throws IOException {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        this.producer = Objects.requireNonNull(producer, "producer must not be null");
        this.creator = Objects.requireNonNull(creator, "creator must not be null");
        this.mustangVersion = mustangVersion();
    }

    /** The version of the Mustang library, e.g. "2.26.0", from the Maven properties in its JAR. */
    static String mustangVersion() throws IOException {
        try (InputStream in = ZUGFeRDExporterFromA3.class.getResourceAsStream(MUSTANG_POM_PROPERTIES)) {
            if (in == null) {
                throw new IOException("the version of Mustang is unknown: " + MUSTANG_POM_PROPERTIES + " not found");
            }
            Properties properties = new Properties();
            properties.load(in);
            String version = properties.getProperty("version");
            if (version == null || version.isBlank()) {
                throw new IOException("the version of Mustang is unknown: no version in " + MUSTANG_POM_PROPERTIES);
            }
            return version;
        }
    }

    /**
     * Creates the XML of the invoice and embeds it into the PDF.
     *
     * @param invoice the invoice
     * @param pdf     the PDF/A-3 document of the invoice, with the pages of the attachments
     * @return the ZUGFeRD invoice
     * @throws InvoiceValidationException if the delegate cannot write the XML or writes another specification
     */
    byte[] embed(Invoice invoice, byte[] pdf) throws InvoiceValidationException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        byte[] xml = delegate.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
        String identifier = specificationIdentifier(xml);
        if (!SPECIFICATION_IDENTIFIER.equals(identifier)) {
            throw new InvoiceValidationException("the XML has the specification identifier (BT-24) \"" + identifier
                    + "\", but the ZUGFeRD profile EN 16931 needs \"" + SPECIFICATION_IDENTIFIER + "\"");
        }
        return embed(pdf, xml);
    }

    /** Embeds the XML as it is; the profile is not checked. */
    byte[] embed(byte[] pdf, byte[] xml) {
        Objects.requireNonNull(pdf, "pdf must not be null");
        Objects.requireNonNull(xml, "xml must not be null");
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        try (ZUGFeRDExporterFromA3 exporter = new DocumentInformationExporter(mustangVersion)) {
            exporter.setProducer(producer)
                    .setCreator(creator)
                    .setCreatorTool(creator)
                    .setProfile(PROFILE)
                    // Mustang would declare PDF/A-3u by default; the documents are created as PDF/A-3b
                    .setConformanceLevel(PDFAConformanceLevel.BASIC)
                    .load(pdf);
            exporter.setXML(xml);
            exporter.export(result);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot embed the XML into the PDF: " + e.getMessage(), e);
        } catch (RuntimeException e) {
            throw new IllegalStateException("cannot embed the XML into the PDF: " + e.getMessage(), e);
        }
        return result.toByteArray();
    }

    /** The specification identifier (BT-24) of the CII XML. */
    private static String specificationIdentifier(byte[] xml) throws InvoiceValidationException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            XPath xpath = XPathFactory.newInstance().newXPath();
            xpath.setNamespaceContext(new Namespaces());
            return xpath.evaluate(SPECIFICATION_IDENTIFIER_PATH, document);
        } catch (SAXException | XPathExpressionException e) {
            throw new InvoiceValidationException("the XML cannot be read: " + e.getMessage(), e);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Namespaces implements NamespaceContext {

        @Override
        public String getNamespaceURI(String prefix) {
            return NAMESPACES.getOrDefault(prefix, XMLConstants.NULL_NS_URI);
        }

        @Override
        public String getPrefix(String namespaceUri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Iterator<String> getPrefixes(String namespaceUri) {
            throw new UnsupportedOperationException();
        }
    }

    /**
     * Adjusts the metadata that Mustang writes. This subclass uses extension points that Mustang provides (the
     * protected methods {@code writeDublinCoreSchema} and {@code writeDocumentInformation}); Mustang has no setters
     * for title, author and subject.
     * <ul>
     *   <li>Dublin Core (XMP): Mustang writes the creator as {@code dc:creator} and no title. Instead, title,
     *       author and subject of the document information (written by the template, Mustang leaves them
     *       unchanged) become {@code dc:title}, {@code dc:creator} and {@code dc:description}, so the
     *       document information and the XMP metadata agree. A value the template does not set (or sets
     *       empty) is left out of both.</li>
     *   <li>Creator (document information): names the creating application, like the XMP creator tool, so
     *       it gets the same value.</li>
     *   <li>Producer: Mustang appends "(via mustangproject.org &lt;version&gt;)", but in 2.26.0 the version is
     *       an unreplaced placeholder "${project.version}". The version of the Mustang library is filled in;
     *       once Mustang writes it itself, there is nothing left to replace.</li>
     * </ul>
     */
    private static final class DocumentInformationExporter extends ZUGFeRDExporterFromA3 {

        private final String mustangVersion;

        DocumentInformationExporter(String mustangVersion) {
            this.mustangVersion = mustangVersion;
        }

        @Override
        protected void writeDublinCoreSchema(XMPMetadata xmp) {
            DublinCoreSchema dc = getDublinCoreSchema(xmp);
            dc.setFormat("application/pdf");
            dc.addDate(Calendar.getInstance());
            PDDocumentInformation info = doc.getDocumentInformation();
            if (isSet(info.getTitle())) {
                dc.setTitle(info.getTitle());
            }
            if (isSet(info.getAuthor())) {
                dc.addCreator(info.getAuthor());
            }
            if (isSet(info.getSubject())) {
                dc.setDescription(info.getSubject());
            }
        }

        @Override
        protected void writeDocumentInformation() {
            super.writeDocumentInformation();
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setCreator(creatorTool);
            info.setProducer(info.getProducer().replace("${project.version}", mustangVersion));
            // an empty entry has no XMP counterpart (see writeDublinCoreSchema), so it is removed
            if (!isSet(info.getTitle())) {
                info.setTitle(null);
            }
            if (!isSet(info.getAuthor())) {
                info.setAuthor(null);
            }
            if (!isSet(info.getSubject())) {
                info.setSubject(null);
            }
        }

        private static boolean isSet(String value) {
            return value != null && !value.isBlank();
        }
    }
}
