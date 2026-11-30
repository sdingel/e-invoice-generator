package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;

import de.kosit.validationtool.api.AcceptRecommendation;
import de.kosit.validationtool.api.Check;
import de.kosit.validationtool.api.Configuration;
import de.kosit.validationtool.api.InputFactory;
import de.kosit.validationtool.api.Result;
import de.kosit.validationtool.impl.DefaultCheck;
import de.kosit.validationtool.impl.xml.ProcessorProvider;
import de.steffendingel.einvoicegenerator.archive.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdInvoiceReader;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlEmbedder;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlGenerator;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.html.FreemarkerHtmlRenderer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.Seller;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.numbering.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxTextVerifier;
import de.steffendingel.einvoicegenerator.pdf.VeraPdfValidator;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XPathCompiler;
import net.sf.saxon.s9api.XPathSelector;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mustangproject.ZUGFeRD.ZUGFeRDImporter;

/**
 * Validates a generated e-invoice with the KoSIT validator, the reference validator in Germany, in addition to
 * Mustang in step ⑨. The tool itself does not use KoSIT; its configuration is checked in under
 * {@code src/test/resources/kosit/} (see the README there).
 *
 * <p>As in step ⑨, errors and warnings fail the test, notices are ignored.
 */
class KositValidationTest {

    private static Processor processor;
    private static Check kosit;
    private static Invoice invoice;
    private static byte[] xml;

    @BeforeAll
    static void createAnEInvoiceAndLoadTheKositConfiguration(@TempDir Path tempDir) throws Exception {
        URI configuration = Objects.requireNonNull(
                KositValidationTest.class.getResource("/kosit/xrechnung-3.0.2-validator-configuration-2026-08-31/scenarios.xml")).toURI();
        processor = ProcessorProvider.getProcessor();
        kosit = new DefaultCheck(processor, Configuration.load(configuration, configuration.resolve(".")).build(processor));

        Path counter = Files.writeString(tempDir.resolve("invoice-counter"), "302\n");
        OpenHtmlToPdfConverter converter = new OpenHtmlToPdfConverter(null);
        InvoiceService service = new InvoiceService(new FileInvoiceNumberSource(counter),
                new InvoiceCalculator(TestData.seller()), new FreemarkerHtmlRenderer(), converter,
                new PdfBoxTextVerifier(), InvoiceFormat.defaults(), new PdfBoxPageAppender(), new VeraPdfValidator(),
                new ZugferdXmlGenerator(), new ZugferdXmlEmbedder(), new MustangValidator(),
                new FileInvoiceArchive(tempDir.resolve("invoices"), null), new ZugferdInvoiceReader());
        Timesheet timesheet = new Timesheet("stundennachweis-2026-10.pdf", "Stundennachweis 10/2026", converter.convert(
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Nachweis</title></head>"
                        + "<body style=\"font-family: Carlito\"><p>Stundennachweis 10/2026</p></body></html>"));
        invoice = service.prepare(TestData.request("37.5"));
        String stored = service.generate(invoice, List.of(timesheet), step -> { });

        // The XML as a receiving system gets it: extracted from the finished PDF
        xml = new ZUGFeRDImporter(new ByteArrayInputStream(Files.readAllBytes(Path.of(stored)))).getRawXML();
    }

    @Test
    void theEInvoiceContainsAllReferencesAndTheSellerContact() {
        References references = invoice.references();
        Seller seller = invoice.seller();
        assertThat(references.contract()).isNotNull();
        assertThat(references.orderNumber()).isNotNull();
        assertThat(references.buyerReference()).isNotNull();
        assertThat(references.supplierNumber()).isNotNull();
        assertThat(new String(xml, StandardCharsets.UTF_8))
                .contains(references.contract(), references.orderNumber(), references.buyerReference(),
                        references.supplierNumber())
                .contains("<ram:DefinedTradeContact>", seller.phone(), seller.email());
    }

    @Test
    void kositAcceptsTheEInvoiceWithoutErrorsAndWarnings() {
        Result result = kosit.checkInput(InputFactory.read(xml, "invoice.xml"));

        assertThat(result.getProcessingErrors()).isEmpty();
        assertThat(scenarios(result)).containsExactly("EN16931 (CII)");
        assertThat(problems(result)).isEmpty();
        assertThat(result.getAcceptRecommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositAcceptsAnInvoiceInAnotherCurrency() throws Exception {
        Invoice inDkk = new InvoiceCalculator(TestData.seller(), InvoiceFormat.defaults(), new PaymentNote(null), new CancellationNote(null),
                Settings.DEFAULT_VAT_RATE, "DKK").calculate(TestData.request("37.5"), "302");
        byte[] dkkXml = new ZugferdXmlGenerator().generateXml(inDkk, List.of());
        assertThat(new String(dkkXml, StandardCharsets.UTF_8)).contains("<ram:InvoiceCurrencyCode>DKK</ram:InvoiceCurrencyCode>");

        Result result = kosit.checkInput(InputFactory.read(dkkXml, "invoice.xml"));

        assertThat(problems(result)).isEmpty();
        assertThat(result.getAcceptRecommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositAcceptsACancellationWithNegativeAmounts() throws Exception {
        byte[] cancellationXml = new ZugferdXmlGenerator().generateXml(TestData.cancellation("Falscher Stundensatz"),
                List.of());
        // KoSIT would also accept the wrong sign (even type code 381 with negative amounts), so it is checked here
        assertThat(new String(cancellationXml, StandardCharsets.UTF_8))
                .contains("<ram:TypeCode>384</ram:TypeCode>")
                .contains("<ram:BilledQuantity unitCode=\"HUR\">-37.5000</ram:BilledQuantity>")
                .contains("<ram:TaxBasisTotalAmount>-3562.50</ram:TaxBasisTotalAmount>")
                .contains("<ram:GrandTotalAmount>-4239.38</ram:GrandTotalAmount>")
                .contains("<ram:DuePayableAmount>-4239.38</ram:DuePayableAmount>");

        Result result = kosit.checkInput(InputFactory.read(cancellationXml, "cancellation.xml"));

        assertThat(scenarios(result)).containsExactly("EN16931 (CII)");
        assertThat(problems(result)).isEmpty();
        assertThat(result.getAcceptRecommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositFindsAContradictionInTheXml() {
        String manipulated = new String(xml, StandardCharsets.UTF_8).replace(
                "<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                "<ram:GrandTotalAmount>9999.99</ram:GrandTotalAmount>");
        assertThat(manipulated).contains("9999.99");

        Result result = kosit.checkInput(InputFactory.read(manipulated.getBytes(StandardCharsets.UTF_8), "invoice.xml"));

        assertThat(problems(result)).anySatisfy(problem -> assertThat(problem).startsWith("error:").contains("BR-CO-15"));
        assertThat(result.getAcceptRecommendation()).isEqualTo(AcceptRecommendation.REJECT);
    }

    /** The names of the scenarios that KoSIT applied, from the report. */
    private static List<String> scenarios(Result result) {
        return evaluate(result, "/rep:report/rep:scenarioMatched/s:scenario/s:name/normalize-space()");
    }

    /** All messages of the report with level error or warning (schema and Schematron), without notices. */
    private static List<String> problems(Result result) {
        return evaluate(result, "/rep:report//rep:message[@level = ('error', 'warning')]"
                + "/concat(@level, ': ', @code, ' ', normalize-space())");
    }

    private static List<String> evaluate(Result result, String xpath) {
        try {
            XPathCompiler compiler = processor.newXPathCompiler();
            compiler.declareNamespace("rep", "http://www.xoev.de/de/validator/varl/1");
            compiler.declareNamespace("s", "http://www.xoev.de/de/validator/framework/1/scenarios");
            XPathSelector selector = compiler.compile(xpath).load();
            selector.setContextItem(result.getReport());
            List<String> values = new ArrayList<>();
            selector.evaluate().forEach(item -> values.add(item.getStringValue()));
            return values;
        } catch (SaxonApiException e) {
            throw new IllegalStateException(e);
        }
    }
}
