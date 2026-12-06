package de.steffendingel.einvoicegenerator.xml;

import static org.assertj.core.api.Assertions.assertThat;

import de.kosit.validationtool.api.AcceptRecommendation;
import de.steffendingel.einvoicegenerator.KositValidator;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.model.ValidationResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Validates the written XML against EN 16931 with KoSIT, the reference validator in Germany, and with the Mustang
 * validator, which the ZUGFeRD layer runs on every invoice it writes. Errors and warnings fail the test, notices are
 * ignored (as in the ZUGFeRD layer). KoSIT also accepts a wrong sign of the amounts; {@link CiiWriterTest} checks it.
 */
class CiiValidationTest {

    private static final XmlInvoiceCodec CODEC = new XmlInvoiceCodec();

    /**
     * The rules CII-SR-475 and CII-SR-476 of the CEN Schematron (1.3.16, in KoSIT and Mustang) have a wrong context:
     * they allow only one description and one content among all supporting documents, not per document, so that
     * several attachments (BG-24 is 0..n) give two warnings
     * (<a href="https://github.com/ConnectingEurope/eInvoicing-EN16931/issues/508">eInvoicing-EN16931#508</a>).
     * The XRechnung scenarios of KoSIT lower them to notices, the scenario EN16931 (CII) does not. Until this is
     * fixed, an invoice with several attachments fails the validation of the ZUGFeRD layer.
     */
    private static final List<String> FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS = List.of("CII-SR-475", "CII-SR-476");

    @ParameterizedTest(name = "{0}")
    @MethodSource("de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodecTest#invoices")
    void theWrittenXmlIsValid(String description, Invoice invoice) throws Exception {
        byte[] xml = CODEC.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));

        if (invoice.attachments().size() > 1) {
            assertOnlyTheFalseWarnings(xml, description);
        } else {
            assertValid(xml, description);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("de.steffendingel.einvoicegenerator.xml.CiiGoldenFileTest#goldenFiles")
    void everyGoldenFileIsValid(Path goldenFile) throws Exception {
        assertValid(Files.readAllBytes(goldenFile), goldenFile.getFileName().toString());
    }

    private static void assertValid(byte[] xml, String name) throws Exception {
        KositValidator.Report report = KositValidator.instance().validate(xml, name);
        assertThat(report.processingErrors()).isEmpty();
        assertThat(report.scenarios()).containsExactly("EN16931 (CII)");
        assertThat(report.problems()).isEmpty();
        assertThat(report.recommendation()).isEqualTo(AcceptRecommendation.ACCEPTABLE);

        ValidationResult mustang = new MustangValidator().validate(xml);
        assertThat(mustang.problems()).isEmpty();
        assertThat(mustang.valid()).isTrue();
    }

    /** If this fails because the warnings are gone, the CEN rules are fixed: remove the exception. */
    private static void assertOnlyTheFalseWarnings(byte[] xml, String name) throws Exception {
        KositValidator.Report report = KositValidator.instance().validate(xml, name);
        assertThat(report.processingErrors()).isEmpty();
        assertThat(report.scenarios()).containsExactly("EN16931 (CII)");
        assertThat(report.problems()).hasSize(2).allSatisfy(problem -> assertThat(problem).startsWith("warning:"))
                .anySatisfy(problem -> assertThat(problem).contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(0)))
                .anySatisfy(problem -> assertThat(problem).contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(1)));

        ValidationResult mustang = new MustangValidator().validate(xml);
        assertThat(mustang.problems()).hasSize(2).allSatisfy(problem -> assertThat(problem).startsWith("warning:"))
                .anySatisfy(problem -> assertThat(problem).contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(0)))
                .anySatisfy(problem -> assertThat(problem).contains(FALSE_WARNINGS_FOR_SEVERAL_ATTACHMENTS.get(1)));
    }
}
