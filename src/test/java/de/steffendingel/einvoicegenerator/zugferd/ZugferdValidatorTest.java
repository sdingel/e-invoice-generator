package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Step 4 of writing a ZUGFeRD invoice: Mustang's validator on the finished invoice. */
class ZugferdValidatorTest {

    private static final ZugferdValidator VALIDATOR = new ZugferdValidator();

    private static byte[] pdf;
    private static String xml;
    private static XmlEmbedder embedder;

    @BeforeAll
    static void createPdfAndXml() throws Exception {
        Invoice invoice = PdfTestSupport.invoice();
        pdf = new PdfCreator(Images.load(null, null), DisplayFormat.defaults())
                .create(invoice, new HtmlCreator(null, null, DisplayFormat.defaults(), BANK_ACCOUNT).create(invoice));
        xml = new String(new XmlInvoiceCodec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII)),
                StandardCharsets.UTF_8);
        embedder = new XmlEmbedder(new XmlInvoiceCodec(), PdfTestSupport.PRODUCER, PdfTestSupport.PRODUCER);
    }

    private static byte[] embed(String xml) {
        return embedder.embed(pdf, xml.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void acceptsAValidInvoiceWithoutWarnings() throws InvoiceValidationException {
        byte[] eInvoice = embed(xml);

        assertThat(VALIDATOR.problems(eInvoice)).isEmpty();
        VALIDATOR.validate(eInvoice);
    }

    @Test
    void findsAContradictionInTheXml() throws InvoiceValidationException {
        String manipulated = xml.replace("<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                "<ram:GrandTotalAmount>9999.99</ram:GrandTotalAmount>");
        assertThat(manipulated).contains("9999.99");

        assertThat(VALIDATOR.problems(embed(manipulated)))
                .isNotEmpty()
                .anySatisfy(problem -> assertThat(problem).startsWith("error:"));
    }

    @Test
    void reportsWarningsAsFindings() throws InvoiceValidationException {
        // Without the delivery date, the delivery element is empty → warning PEPPOL-EN16931-R008
        String withoutDeliveryDate = xml.replaceAll(
                "(?s)<ram:ActualDeliverySupplyChainEvent>.*?</ram:ActualDeliverySupplyChainEvent>", "");
        assertThat(withoutDeliveryDate).isNotEqualTo(xml);

        assertThat(VALIDATOR.problems(embed(withoutDeliveryDate)))
                .anySatisfy(problem -> assertThat(problem).startsWith("warning:").contains("R008"));
    }

    @Test
    void reportsAllFindingsOnePerLine() {
        String manipulated = xml.replace("<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                "<ram:GrandTotalAmount>9999.99</ram:GrandTotalAmount>");
        byte[] eInvoice = embed(manipulated);

        assertThatThrownBy(() -> VALIDATOR.validate(eInvoice))
                .isInstanceOf(InvoiceValidationException.class)
                .satisfies(e -> assertThat(e.getMessage().split("\n"))
                        .containsExactlyElementsOf(VALIDATOR.problems(eInvoice)));
    }

    @Test
    void rejectsAPdfWithoutXml() throws InvoiceValidationException {
        assertThat(VALIDATOR.problems(pdf)).isNotEmpty();
    }
}
