package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.xml.MustangTestValidator;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mustangproject.ZUGFeRD.ZUGFeRDImporter;

/**
 * The layers as the application wires them: the ZUGFeRD layer with the XML layer as its delegate. The result is
 * checked from outside, as a receiving system would: Mustang's validator and Mustang's importer, not the layers'
 * own code.
 */
class EInvoiceChainTest {

    private static Invoice invoice;
    private static InvoiceCodec codec;
    private static byte[] eInvoice;

    @BeforeAll
    static void writeAnEInvoice() throws Exception {
        // a checked-in example: a newly created PDF would change the XML on every run (see timesheet/README.md)
        invoice = InvoiceBuilder.copyOf(TestData.invoice()).attachments(List.of(new Attachment(
                "stundennachweis-2026-10.pdf", "Tätigkeitsbericht 10/2026",
                resource("/timesheet/stundennachweis-2026-10.pdf")))).build();
        codec = new ZugferdInvoiceCodec(new XmlInvoiceCodec(),
                ZugferdConfiguration.defaults(BANK_ACCOUNT, "E-invoice chain test"));
        eInvoice = codec.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = EInvoiceChainTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("test resource not found: " + name);
            }
            return in.readAllBytes();
        }
    }

    @Test
    void theResultIsAValidEInvoiceWithoutWarnings() throws Exception {
        assertThat(MustangTestValidator.problems(eInvoice, "invoice.pdf")).isEmpty();
    }

    @Test
    void theEmbeddedXmlIsTheXmlOfTheXmlLayer() throws Exception {
        byte[] xml = new ZUGFeRDImporter(new ByteArrayInputStream(eInvoice)).getRawXML();

        assertThat(xml).isEqualTo(new XmlInvoiceCodec().writeInvoice(new InvoiceWithFormat(invoice,
                InvoiceFormat.CII)));
    }

    @Test
    void theVisibleInvoiceIsFollowedByTheTimesheet() throws IOException {
        try (PDDocument document = Loader.loadPDF(eInvoice)) {
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Rechnung Nr. 302");
        }
    }

    @Test
    void readsBackToTheModel() throws Exception {
        assertThat(codec.readInvoice(eInvoice)).isEqualTo(new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));
    }
}
