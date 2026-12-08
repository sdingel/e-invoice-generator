package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import de.kosit.validationtool.api.AcceptRecommendation;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.business.CancellationNote;
import de.steffendingel.einvoicegenerator.business.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.business.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PaymentNote;
import de.steffendingel.einvoicegenerator.business.PaymentReference;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.business.ReplacementNote;
import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.business.TimesheetLabel;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.xml.KositValidator;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;
import de.steffendingel.einvoicegenerator.zugferd.BankAccount;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdConfiguration;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdInvoiceCodec;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mustangproject.ZUGFeRD.ZUGFeRDImporter;

/**
 * Validates a generated e-invoice with the KoSIT validator ({@link KositValidator}), the reference validator in
 * Germany, in addition to Mustang, which validates every invoice when it is written.
 *
 * <p>As there, errors and warnings fail the test, notices are ignored.
 */
class KositValidationTest {

    private static KositValidator kosit;
    private static Invoice invoice;
    private static byte[] xml;

    @BeforeAll
    static void createAnEInvoiceAndLoadTheKositConfiguration(@TempDir Path tempDir) throws Exception {
        kosit = KositValidator.instance();

        Path counter = Files.writeString(tempDir.resolve("invoice-counter"), "302\n");
        InvoiceService service = new InvoiceService(new FileInvoiceNumberSource(counter),
                new InvoiceFactory(TestData.seller()),
                new ZugferdInvoiceCodec(new XmlInvoiceCodec(),
                        ZugferdConfiguration.defaults(BankAccount.of(TestData.seller()), "KoSIT test")),
                new FileInvoiceArchive(tempDir.resolve("invoices"), null));
        PreparedInvoice prepared = service.prepare(TestData.request("37.5"), false);
        invoice = prepared.invoice();
        String stored = service.generate(prepared);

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
        Invoice inDkk = new InvoiceFactory(TestData.seller(), DisplayFormat.defaults(), new PaymentNote(null),
                new PaymentReference(null), new CancellationNote(null), new ReplacementNote(null),
                new TimesheetLabel(null), InvoiceFactory.DEFAULT_VAT_RATE, "DKK")
                .create(TestData.request("37.5"), "302");
        byte[] dkkXml = cii(inDkk);
        assertThat(new String(dkkXml, StandardCharsets.UTF_8)).contains("<ram:InvoiceCurrencyCode>DKK</ram:InvoiceCurrencyCode>");

        KositValidator.Report report = kosit.validate(dkkXml, "invoice.xml");

        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    @Test
    void kositAcceptsACancellationWithNegativeAmounts() throws Exception {
        byte[] cancellationXml = cii(TestData.cancellation("Falscher Stundensatz"));
        // KoSIT would also accept the wrong sign (even type code 381 with negative amounts), so it is checked here
        assertThat(new String(cancellationXml, StandardCharsets.UTF_8))
                .contains("<ram:TypeCode>384</ram:TypeCode>")
                .contains("<ram:BilledQuantity unitCode=\"HUR\">-37.50</ram:BilledQuantity>")
                .contains("<ram:TaxBasisTotalAmount>-3562.50</ram:TaxBasisTotalAmount>")
                .contains("<ram:GrandTotalAmount>-4239.38</ram:GrandTotalAmount>")
                .contains("<ram:DuePayableAmount>-4239.38</ram:DuePayableAmount>");

        KositValidator.Report report = kosit.validate(cancellationXml, "cancellation.xml");

        assertThat(report.scenarios()).containsExactly("EN16931 (CII)");
        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);
    }

    private static byte[] cii(Invoice invoice) throws Exception {
        return new XmlInvoiceCodec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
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
