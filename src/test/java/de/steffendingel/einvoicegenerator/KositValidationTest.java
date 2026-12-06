package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;

import de.kosit.validationtool.api.AcceptRecommendation;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.archive.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdInvoiceReader;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlEmbedder;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlGenerator;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.html.FreemarkerHtmlRenderer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.numbering.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxTextVerifier;
import de.steffendingel.einvoicegenerator.pdf.VeraPdfValidator;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mustangproject.ZUGFeRD.ZUGFeRDImporter;

/**
 * Validates a generated e-invoice with the KoSIT validator ({@link KositValidator}), the reference validator in
 * Germany, in addition to Mustang in step ⑨.
 *
 * <p>As in step ⑨, errors and warnings fail the test, notices are ignored.
 */
class KositValidationTest {

    private static KositValidator kosit;
    private static Invoice invoice;
    private static byte[] xml;

    @BeforeAll
    static void createAnEInvoiceAndLoadTheKositConfiguration(@TempDir Path tempDir) throws Exception {
        kosit = KositValidator.instance();

        Path counter = Files.writeString(tempDir.resolve("invoice-counter"), "302\n");
        OpenHtmlToPdfConverter converter = new OpenHtmlToPdfConverter(null);
        InvoiceService service = new InvoiceService(new FileInvoiceNumberSource(counter),
                new InvoiceCalculator(TestData.seller()), new FreemarkerHtmlRenderer(), converter,
                new PdfBoxTextVerifier(), DisplayFormat.defaults(), new PdfBoxPageAppender(), new VeraPdfValidator(),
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
        KositValidator.Report report = kosit.validate(xml, "invoice.xml");

        assertThat(report.processingErrors()).isEmpty();
        assertThat(report.scenarios()).containsExactly("EN16931 (CII)");
        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositAcceptsAnInvoiceInAnotherCurrency() throws Exception {
        Invoice inDkk = new InvoiceCalculator(TestData.seller(), DisplayFormat.defaults(), new PaymentNote(null), new CancellationNote(null),
                Settings.DEFAULT_VAT_RATE, "DKK").calculate(TestData.request("37.5"), "302");
        byte[] dkkXml = new ZugferdXmlGenerator().generateXml(inDkk, List.of());
        assertThat(new String(dkkXml, StandardCharsets.UTF_8)).contains("<ram:InvoiceCurrencyCode>DKK</ram:InvoiceCurrencyCode>");

        KositValidator.Report report = kosit.validate(dkkXml, "invoice.xml");

        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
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

        KositValidator.Report report = kosit.validate(cancellationXml, "cancellation.xml");

        assertThat(report.scenarios()).containsExactly("EN16931 (CII)");
        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositFindsAContradictionInTheXml() {
        String manipulated = new String(xml, StandardCharsets.UTF_8).replace(
                "<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                "<ram:GrandTotalAmount>9999.99</ram:GrandTotalAmount>");
        assertThat(manipulated).contains("9999.99");

        KositValidator.Report report = kosit.validate(manipulated.getBytes(StandardCharsets.UTF_8), "invoice.xml");

        assertThat(report.problems()).anySatisfy(problem -> assertThat(problem).startsWith("error:").contains("BR-CO-15"));
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.REJECT);
    }
}
