package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.xmpbox.XMPMetadata;
import org.apache.xmpbox.schema.DublinCoreSchema;
import org.apache.xmpbox.type.BadFieldValueException;
import org.apache.xmpbox.xml.DomXmpParser;
import org.apache.xmpbox.xml.XmpParsingException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Step 3 of writing a ZUGFeRD invoice: the XML of the delegate, embedded with the metadata. */
class XmlEmbedderTest {

    private static final String CREATOR = "E-Invoice Generator (test) (https://example.com/e-invoice-generator)";

    private static PdfCreator pdfCreator;
    private static XmlEmbedder embedder;
    private static Invoice invoice;
    private static byte[] pdf;
    private static byte[] xml;
    private static byte[] eInvoice;

    @BeforeAll
    static void embed() throws Exception {
        invoice = PdfTestSupport.invoice();
        pdfCreator = new PdfCreator(Images.load(null, null), DisplayFormat.defaults());
        pdf = pdfCreator.create(invoice,
                new HtmlCreator(null, null, DisplayFormat.defaults(), BANK_ACCOUNT).create(invoice));
        xml = new XmlInvoiceCodec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
        embedder = new XmlEmbedder(new XmlInvoiceCodec(), PdfTestSupport.PRODUCER, CREATOR);
        eInvoice = embedder.embed(invoice, pdf);
    }

    private static XMPMetadata xmp(PDDocument document) throws IOException {
        try {
            return new DomXmpParser().parse(document.getDocumentCatalog().getMetadata().toByteArray());
        } catch (XmpParsingException e) {
            throw new IOException(e);
        }
    }

    private static String xmpText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new String(document.getDocumentCatalog().getMetadata().toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Nested
    class Embedding {

        @Test
        void embedsTheXmlOfTheDelegateUnchanged() throws Exception {
            assertThat(new XmlExtractor().extract(eInvoice)).isEqualTo(xml);
        }

        @Test
        void keepsAllPagesAndTheVisibleInvoice() throws IOException {
            try (PDDocument document = Loader.loadPDF(eInvoice)) {
                assertThat(document.getNumberOfPages()).isEqualTo(2);
                assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Rechnung Nr. 302");
            }
        }

        @Test
        void isStillPdfA3b() throws Exception {
            assertThat(pdfCreator.checkPdfA(eInvoice)).isEmpty();
        }

        @Test
        void declaresPdfA3bAndTheZugferdProfileEn16931() throws IOException {
            assertThat(xmpText(eInvoice))
                    .containsPattern("pdfaid:part[^0-9]*3")
                    .containsPattern("pdfaid:conformance[^A-Z]*B")
                    .contains("EN 16931")
                    .contains("factur-x.xml");
        }

        @Test
        void rejectsInputThatIsNotAPdf() {
            assertThatThrownBy(() -> embedder.embed("no pdf".getBytes(), xml))
                    .isInstanceOf(UncheckedIOException.class)
                    .hasMessageStartingWith("cannot embed the XML into the PDF: ");
        }
    }

    /** The layer writes the profile EN 16931, so the delegate must write its specification identifier. */
    @Nested
    class Profile {

        /** A delegate that writes the XML of the XML layer with another specification identifier. */
        private static InvoiceCodec writing(String identifier) {
            return new InvoiceCodec() {
                @Override
                public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
                    return new String(new XmlInvoiceCodec().writeInvoice(invoiceWithFormat), StandardCharsets.UTF_8)
                            .replace(XmlEmbedder.SPECIFICATION_IDENTIFIER, identifier)
                            .getBytes(StandardCharsets.UTF_8);
                }

                @Override
                public InvoiceWithFormat readInvoice(byte[] input) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        @Test
        void isTheOneOfTheXmlLayer() {
            assertThat(new String(xml, StandardCharsets.UTF_8)).contains(XmlEmbedder.SPECIFICATION_IDENTIFIER);
        }

        @Test
        void anotherSpecificationIdentifierIsRejected() throws IOException {
            String xrechnung = "urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0";
            XmlEmbedder withXrechnung = new XmlEmbedder(writing(xrechnung), PdfTestSupport.PRODUCER, CREATOR);

            assertThatThrownBy(() -> withXrechnung.embed(invoice, pdf))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the XML has the specification identifier (BT-24) \"" + xrechnung
                            + "\", but the ZUGFeRD profile EN 16931 needs \"urn:cen.eu:en16931:2017\"");
        }

        @Test
        void findingsOfTheDelegateArePassedOn() {
            InvoiceCodec failing = new InvoiceCodec() {
                @Override
                public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
                    throw new InvoiceValidationException("finding of the delegate");
                }

                @Override
                public InvoiceWithFormat readInvoice(byte[] input) {
                    throw new UnsupportedOperationException();
                }
            };

            assertThatThrownBy(() -> new XmlEmbedder(failing, PdfTestSupport.PRODUCER, CREATOR).embed(invoice, pdf))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("finding of the delegate");
        }
    }

    @Nested
    class Metadata {

        @Test
        void mustangVersionIsReadFromTheLibrary() throws IOException {
            assertThat(XmlEmbedder.mustangVersion()).matches("\\d+\\.\\d+\\.\\d+.*");
        }

        @Test
        void producerAndCreatorComeFromTheConfiguration() throws IOException {
            try (PDDocument document = Loader.loadPDF(eInvoice)) {
                assertThat(document.getDocumentInformation().getProducer()).isEqualTo(PdfTestSupport.PRODUCER
                        + " (via mustangproject.org " + XmlEmbedder.mustangVersion() + ")");
                assertThat(document.getDocumentInformation().getCreator()).isEqualTo(CREATOR);
            }
            assertThat(xmpText(eInvoice))
                    .contains("<pdf:Producer>" + PdfTestSupport.PRODUCER + "</pdf:Producer>")
                    .contains("<xmp:CreatorTool>" + CREATOR + "</xmp:CreatorTool>")
                    .doesNotContain("${project.version}");
        }

        @Test
        void repeatsTitleAuthorAndSubjectInTheXmpMetadata() throws IOException, BadFieldValueException {
            try (PDDocument document = Loader.loadPDF(eInvoice)) {
                PDDocumentInformation info = document.getDocumentInformation();
                assertThat(info.getTitle()).isEqualTo("Rechnung Nr. 302");
                assertThat(info.getAuthor()).isEqualTo(invoice.seller().name());
                assertThat(info.getSubject()).isEqualTo("Rechnung Nr. 302");
                DublinCoreSchema dc = xmp(document).getDublinCoreSchema();
                assertThat(dc.getTitle()).isEqualTo(info.getTitle());
                assertThat(dc.getCreators()).containsExactly(info.getAuthor());
                assertThat(dc.getDescription()).isEqualTo(info.getSubject());
            }
        }

        @Test
        void leavesOutMetadataThatTheTemplateDoesNotSet() throws Exception {
            byte[] titleOnly = pdfCreator.render(
                    "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Nur Titel</title>"
                            + "<meta name=\"subject\" content=\"\"/></head>"
                            + "<body style=\"font-family: Carlito\"><p>Text</p></body></html>");
            byte[] result = embedder.embed(titleOnly, xml);

            try (PDDocument document = Loader.loadPDF(result)) {
                PDDocumentInformation info = document.getDocumentInformation();
                assertThat(info.getTitle()).isEqualTo("Nur Titel");
                assertThat(info.getAuthor()).isNull();
                assertThat(info.getSubject()).isNull();
                DublinCoreSchema dc = xmp(document).getDublinCoreSchema();
                assertThat(dc.getTitle()).isEqualTo("Nur Titel");
                assertThat(dc.getCreators()).isNullOrEmpty();
                assertThat(dc.getDescription()).isNull();
            }
            assertThat(pdfCreator.checkPdfA(result)).isEmpty();
        }
    }
}
