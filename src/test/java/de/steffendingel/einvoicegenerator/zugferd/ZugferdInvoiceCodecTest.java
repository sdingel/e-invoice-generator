package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.codec;
import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodecTest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The ZUGFeRD layer through its interface, with the real XML layer and with a stand-in delegate. */
class ZugferdInvoiceCodecTest {

    /**
     * Two warnings of the CEN Schematron for several attachments, which are wrong (see {@code CiiValidationTest} of
     * the XML layer). Until the rules are fixed, the layer rejects an invoice with several attachments.
     */
    private static final List<String> FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS = List.of("CII-SR-475", "CII-SR-476");

    /** The example invoice, written once. */
    private static byte[] eInvoice;

    /** A CII document without content: Mustang embeds it, but it is not a valid invoice. */
    private static final String EMPTY_CII = "<rsm:CrossIndustryInvoice"
            + " xmlns:rsm=\"urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100\"/>";

    /** A PDF/A-3b document without XML, for embedding any XML. */
    private static byte[] pdfWithoutXml;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void writeExample() throws Exception {
        eInvoice = write(PdfTestSupport.invoice());
        pdfWithoutXml = new PdfCreator(Images.load(null, null), DisplayFormat.defaults())
                .render(new HtmlCreator(null, null, DisplayFormat.defaults(), BANK_ACCOUNT).create(TestData.invoice()));
    }

    private static int attachments(Arguments arguments) {
        return ((Invoice) arguments.get()[1]).attachments().size();
    }

    /** The models of the XML layer that the layer can write: at most one attachment (see above). */
    static Stream<Arguments> writableInvoices() {
        return XmlInvoiceCodecTest.invoices().filter(arguments -> attachments(arguments) <= 1);
    }

    static Stream<Arguments> invoicesWithSeveralAttachments() {
        return XmlInvoiceCodecTest.invoices().filter(arguments -> attachments(arguments) > 1);
    }

    @Nested
    class RoundTrip {

        @ParameterizedTest(name = "{0}")
        @MethodSource("de.steffendingel.einvoicegenerator.zugferd.ZugferdInvoiceCodecTest#writableInvoices")
        @SuppressWarnings("unused") // the first parameter only names the test case
        void readsBackTheModelThatWasWritten(String description, Invoice model) throws Exception {
            Invoice invoice = PdfTestSupport.withUsableAttachments(model);

            InvoiceWithFormat read = codec().readInvoice(writeWithItsBankDetails(invoice));

            assertThat(read.format()).isEqualTo(InvoiceFormat.ZUGFERD);
            assertThat(read.invoice()).isEqualTo(invoice);
        }

        /** The configured bank details must be those of an invoice; some models have other ones. */
        private byte[] writeWithItsBankDetails(Invoice invoice) throws Exception {
            if (invoice.isCancellation() || BANK_ACCOUNT.isOf(invoice.seller())) {
                return write(invoice);
            }
            return new ZugferdInvoiceCodec(new XmlInvoiceCodec(), ZugferdConfiguration.defaults(
                    BankAccount.of(invoice.seller()), PdfTestSupport.PRODUCER))
                    .writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));
        }

        @Test
        void coversInvoicesCancellationsAndAllAttachmentCountsThatCanBeWritten() {
            List<Invoice> invoices = writableInvoices().map(arguments -> (Invoice) arguments.get()[1]).toList();

            assertThat(invoices).anySatisfy(invoice -> assertThat(invoice.isCancellation()).isTrue());
            assertThat(invoices).anySatisfy(invoice -> assertThat(invoice.attachments()).isEmpty());
            assertThat(invoices).anySatisfy(invoice -> assertThat(invoice.attachments()).hasSize(1));
            assertThat(invoicesWithSeveralAttachments()).isNotEmpty();
        }

        /** If this fails because the warnings are gone, the CEN rules are fixed: allow several attachments. */
        @ParameterizedTest(name = "{0}")
        @MethodSource("de.steffendingel.einvoicegenerator.zugferd.ZugferdInvoiceCodecTest#invoicesWithSeveralAttachments")
        @SuppressWarnings("unused") // the first parameter only names the test case
        void severalAttachmentsGiveExactlyTheTwoFalseWarnings(String description, Invoice model) throws Exception {
            Invoice invoice = PdfTestSupport.withUsableAttachments(model);

            assertThatThrownBy(() -> write(invoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .satisfies(e -> assertThat(e.getMessage().split("\n")).hasSize(2)
                            .allSatisfy(problem -> assertThat(problem).startsWith("warning:"))
                            .anySatisfy(problem -> assertThat(problem)
                                    .contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(0)))
                            .anySatisfy(problem -> assertThat(problem)
                                    .contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(1))));
        }

        @Test
        void theResultIsAPdfWithTheInvoiceAndTheAttachedPages() throws IOException {
            try (PDDocument document = Loader.loadPDF(eInvoice)) {
                assertThat(document.getNumberOfPages()).isEqualTo(2);
                assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Rechnung Nr. 302");
            }
        }
    }

    /**
     * A stand-in for the XML layer: writing goes to the real XML layer, reading returns a fixed model that does not
     * match the visible PDF. Every call is recorded.
     */
    private static final class StandIn implements InvoiceCodec {

        /** A model that differs from the visible PDF of the example: another number, buyer and amount. */
        static final Invoice FIXED = InvoiceBuilder.copyOf(TestData.invoice()).invoiceNumber("999")
                .item(TestData.item("1", "1.00")).attachments(List.of()).build();

        final List<InvoiceWithFormat> written = new ArrayList<>();
        final List<byte[]> read = new ArrayList<>();
        UnaryOperator<String> xmlChange = UnaryOperator.identity();
        InvoiceFormat readFormat = InvoiceFormat.CII;

        @Override
        public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
            written.add(invoiceWithFormat);
            String xml = new String(new XmlInvoiceCodec().writeInvoice(invoiceWithFormat), StandardCharsets.UTF_8);
            return xmlChange.apply(xml).getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public InvoiceWithFormat readInvoice(byte[] input) {
            read.add(input);
            return new InvoiceWithFormat(FIXED, readFormat);
        }
    }

    @Nested
    class Delegation {

        private final StandIn standIn = new StandIn();
        private ZugferdInvoiceCodec codec;

        private ZugferdInvoiceCodec codec() throws IOException {
            if (codec == null) {
                codec = new ZugferdInvoiceCodec(standIn,
                        ZugferdConfiguration.defaults(BANK_ACCOUNT, PdfTestSupport.PRODUCER));
            }
            return codec;
        }

        @Test
        void writingCiiIsPassedThrough() throws Exception {
            InvoiceWithFormat cii = new InvoiceWithFormat(TestData.invoice(), InvoiceFormat.CII);

            byte[] xml = codec().writeInvoice(cii);

            assertThat(standIn.written).containsExactly(cii);
            assertThat(xml).isEqualTo(new XmlInvoiceCodec().writeInvoice(cii));
        }

        @Test
        void writingZugferdGetsTheCiiXmlFromTheDelegate() throws Exception {
            Invoice invoice = PdfTestSupport.invoice();

            byte[] pdf = codec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));

            assertThat(standIn.written).containsExactly(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
            assertThat(new XmlExtractor().extract(pdf))
                    .isEqualTo(new XmlInvoiceCodec().writeInvoice(standIn.written.get(0)));
        }

        @Test
        void readingSomethingElseThanAPdfIsPassedThrough() throws Exception {
            byte[] xml = "<rsm:CrossIndustryInvoice/>".getBytes(StandardCharsets.UTF_8);

            InvoiceWithFormat result = codec().readInvoice(xml);

            assertThat(standIn.read).containsExactly(xml);
            assertThat(result).isEqualTo(new InvoiceWithFormat(StandIn.FIXED, InvoiceFormat.CII));
        }

        @Test
        void readingAPdfTakesTheDataOnlyFromTheEmbeddedXml() throws Exception {
            InvoiceWithFormat result = codec().readInvoice(eInvoice);

            assertThat(standIn.read).singleElement().isEqualTo(new XmlExtractor().extract(eInvoice));
            assertThat(result).isEqualTo(new InvoiceWithFormat(StandIn.FIXED, InvoiceFormat.ZUGFERD));
        }

        @Test
        void readingDoesNotValidate() throws Exception {
            // an XML that Mustang's validator would reject: the delegate decides alone what it accepts
            byte[] pdf = new XmlEmbedder(standIn, PdfTestSupport.PRODUCER, PdfTestSupport.PRODUCER)
                    .embed(pdfWithoutXml, EMPTY_CII.getBytes(StandardCharsets.UTF_8));

            assertThat(codec().readInvoice(pdf).invoice()).isEqualTo(StandIn.FIXED);
            assertThat(new String(standIn.read.get(0), StandardCharsets.UTF_8)).isEqualTo(EMPTY_CII);
        }

        @Test
        void theEmbeddedXmlMustBeCii() {
            standIn.readFormat = InvoiceFormat.ZUGFERD;

            assertThatThrownBy(() -> codec().readInvoice(eInvoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the embedded factur-x.xml is not CII but ZUGFERD");
        }

        @Test
        void theDelegateMustWriteTheSpecificationIdentifierOfTheProfile() throws IOException {
            standIn.xmlChange = xml -> xml.replace(XmlEmbedder.SPECIFICATION_IDENTIFIER,
                    "urn:factur-x.eu:1p0:basic");
            InvoiceWithFormat zugferd = new InvoiceWithFormat(PdfTestSupport.invoice(), InvoiceFormat.ZUGFERD);

            assertThatThrownBy(() -> codec().writeInvoice(zugferd))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("(BT-24) \"urn:factur-x.eu:1p0:basic\"");
        }

        @Test
        void findingsOfTheValidatorAreReported() throws IOException {
            standIn.xmlChange = xml -> xml.replace("<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                    "<ram:GrandTotalAmount>9999.99</ram:GrandTotalAmount>");
            InvoiceWithFormat zugferd = new InvoiceWithFormat(PdfTestSupport.invoice(), InvoiceFormat.ZUGFERD);

            assertThatThrownBy(() -> codec().writeInvoice(zugferd))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("error: ");
        }
    }

    @Nested
    class Reading {

        @Test
        void findingsOfTheDelegateNameTheEmbeddedXml() throws Exception {
            byte[] pdf = new XmlEmbedder(new XmlInvoiceCodec(), PdfTestSupport.PRODUCER, PdfTestSupport.PRODUCER)
                    .embed(pdfWithoutXml, EMPTY_CII.getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> codec().readInvoice(pdf))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("factur-x.xml: ");
        }

        @Test
        void aPdfWithoutXmlIsRejected() {
            assertThatThrownBy(() -> codec().readInvoice(pdfWithoutXml))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the PDF contains no embedded factur-x.xml (no embedded files at all)");
        }
    }

    @Nested
    class Writing {

        @Test
        void anUnusableAttachmentIsAFinding() {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice())
                    .attachments(List.of(new Attachment("nachweis.pdf", "Nachweis", "no pdf".getBytes()))).build();

            assertThatThrownBy(() -> write(invoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("the attachment nachweis.pdf is not a readable PDF: ");
        }

        @Test
        void anErrorInTheTemplateIsAFinding() throws IOException {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"), "<p>${invoice.number}</p>");
            ZugferdInvoiceCodec codec = new ZugferdInvoiceCodec(new XmlInvoiceCodec(), new ZugferdConfiguration(
                    template, null, DisplayFormat.defaults(), BANK_ACCOUNT, PdfTestSupport.PRODUCER,
                    PdfTestSupport.PRODUCER));
            InvoiceWithFormat zugferd = new InvoiceWithFormat(PdfTestSupport.invoice(), InvoiceFormat.ZUGFERD);

            assertThatThrownBy(() -> codec.writeInvoice(zugferd))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("error in template own.ftlh: ")
                    .hasMessageContaining("invoice.number");
        }

        @Test
        void anOwnTemplateCanUseTheImagesInItsDirectory() throws Exception {
            String builtIn;
            try (InputStream in = ZugferdInvoiceCodec.class.getResourceAsStream("/templates/invoice.ftlh")) {
                builtIn = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            Path template = Files.writeString(tempDir.resolve("own.ftlh"), builtIn.replace(
                    "Vielen Dank für den Auftrag!",
                    "Vielen Dank für den Auftrag!<img src=\"signature.png\" style=\"height: 1cm\"/>"));
            PdfTestSupport.writePngLogo(tempDir.resolve("signature.png"));
            ZugferdInvoiceCodec codec = new ZugferdInvoiceCodec(new XmlInvoiceCodec(), new ZugferdConfiguration(
                    template, null, DisplayFormat.defaults(), BANK_ACCOUNT, PdfTestSupport.PRODUCER,
                    PdfTestSupport.PRODUCER));

            byte[] pdf = codec.writeInvoice(new InvoiceWithFormat(PdfTestSupport.invoice(), InvoiceFormat.ZUGFERD));

            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(document.getPage(0).getResources().getXObjectNames()).isNotEmpty();
            }
        }
    }

    @Nested
    class Configuration {

        @Test
        void aMissingTemplateIsReportedAtConstruction() {
            assertThatThrownBy(() -> new ZugferdInvoiceCodec(new XmlInvoiceCodec(), new ZugferdConfiguration(
                    tempDir.resolve("missing.ftlh"), null, DisplayFormat.defaults(), BANK_ACCOUNT,
                    PdfTestSupport.PRODUCER, PdfTestSupport.PRODUCER)))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("template not found");
        }

        @Test
        void aMissingLogoIsReportedAtConstruction() {
            assertThatThrownBy(() -> new ZugferdInvoiceCodec(new XmlInvoiceCodec(), new ZugferdConfiguration(
                    null, tempDir.resolve("missing.png"), DisplayFormat.defaults(), BANK_ACCOUNT,
                    PdfTestSupport.PRODUCER, PdfTestSupport.PRODUCER)))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("logo not found");
        }

        @Test
        void producerAndCreatorAreRequired() {
            assertThatThrownBy(() -> new ZugferdConfiguration(null, null, DisplayFormat.defaults(), BANK_ACCOUNT, " ",
                    "creator"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ZugferdConfiguration(null, null, DisplayFormat.defaults(), BANK_ACCOUNT,
                    "producer", null))
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
