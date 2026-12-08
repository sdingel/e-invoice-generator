package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.business.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.business.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.xml.MustangTestValidator;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;
import de.steffendingel.einvoicegenerator.zugferd.BankAccount;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdConfiguration;
import de.steffendingel.einvoicegenerator.zugferd.ZugferdInvoiceCodec;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link InvoiceService} with all real implementations, files in a temporary directory. */
class InvoiceServiceIntegrationTest {

    private static final String PRODUCER = "E-Invoice Generator (test)";

    @TempDir
    Path tempDir;

    private Path counter;
    private Path invoicesDir;

    @BeforeEach
    void createCounter() throws Exception {
        counter = Files.writeString(tempDir.resolve("invoice-counter"), "302\n");
        invoicesDir = tempDir.resolve("invoices");
    }

    private InvoiceService service(Path template) throws Exception {
        ZugferdConfiguration zugferd = new ZugferdConfiguration(template, null, DisplayFormat.defaults(),
                BankAccount.of(TestData.seller()), PRODUCER, PRODUCER);
        return new InvoiceService(new FileInvoiceNumberSource(counter), new InvoiceFactory(TestData.seller()),
                new ZugferdInvoiceCodec(new XmlInvoiceCodec(), zugferd), new FileInvoiceArchive(invoicesDir, null));
    }

    @Test
    void createsAValidEInvoiceFileAndIncrementsTheCounter() throws Exception {
        InvoiceService service = service(null);

        PreparedInvoice prepared = service.prepare(TestData.request("37.5"), false);
        String stored = service.generate(prepared);

        assertThat(Path.of(stored)).isEqualTo(
                invoicesDir.resolve("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf"));
        byte[] eInvoice = Files.readAllBytes(Path.of(stored));
        assertThat(MustangTestValidator.problems(eInvoice, "invoice.pdf")).isEmpty();
        try (PDDocument document = Loader.loadPDF(eInvoice)) {
            // the invoice page and the page of the timesheet
            assertThat(document.getNumberOfPages()).isEqualTo(2);
        }
        assertThat(Files.readString(counter).trim()).isEqualTo("303");
        assertThat(service.findExisting(prepared.customer(), prepared.invoice().period()).notCancelled())
                .containsExactly(stored);

        // Round trip: the stored invoice is read back from its XML
        assertThat(service.loadInvoice("302")).isEqualTo(prepared.invoice());
    }

    @Test
    void aDryRunIsStoredSeparatelyAndLeavesTheCounterAlone() throws Exception {
        InvoiceService service = service(null);

        String stored = service.generateDryRun(service.prepare(TestData.request("37.5"), true));

        assertThat(MustangTestValidator.problems(Files.readAllBytes(Path.of(stored)), "invoice.pdf")).isEmpty();
        assertThat(Path.of(stored).getFileName()).hasToString(
                "2026-11-02 Max Mustermann Beispielkunde Rechnung ENTWURF-302 für 2026-10-dry-run.pdf");
        assertThat(Files.readString(counter).trim()).isEqualTo("302");
        assertThat(service.findExisting(TestData.customer(), TestData.invoice().period()).notCancelled()).isEmpty();
    }

    @Test
    void cancelsAStoredInvoiceWithAValidEInvoiceThatIsReadBack() throws Exception {
        InvoiceService service = service(null);
        service.generate(service.prepare(TestData.request("37.5"), false));
        assertThat(service.findCancellation(service.loadInvoice("302")).cancellation()).isEmpty();

        PreparedInvoice cancellation = service.prepareCancellation(service.loadInvoice("302"), TestData.customer(),
                TestData.CANCELLATION_DATE, "Falscher Stundensatz", false);
        String stored = service.generate(cancellation);

        assertThat(Path.of(stored)).isEqualTo(
                invoicesDir.resolve("2026-12-01 Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf"));
        byte[] eInvoice = Files.readAllBytes(Path.of(stored));
        assertThat(MustangTestValidator.problems(eInvoice, "cancellation.pdf")).isEmpty();
        assertThat(Files.readString(counter).trim()).isEqualTo("304");
        try (PDDocument document = Loader.loadPDF(eInvoice)) {
            assertThat(document.getNumberOfPages()).isEqualTo(1);
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Stornorechnung Nr. 303");
            assertThat(new PDFTextStripper().getText(document))
                    .contains("Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig storniert.")
                    .contains("Grund der Stornierung: Falscher Stundensatz")
                    .contains("-4.239,38 €")
                    // the bank details belong to the letterhead: in the footer, but not in the XML
                    .contains("IBAN: DE89 3704 0044 0532 0130 00")
                    .doesNotContain("Gutschrift");
        }

        Invoice read = service.loadInvoice("303");

        assertThat(read).isEqualTo(cancellation.invoice());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.prepareCancellation(read, TestData.customer(), TestData.CANCELLATION_DATE,
                        null, false))
                .withMessage("invoice 303 is itself a cancellation of invoice 302 and cannot be cancelled");

        // The checks read the stored files back: the invoice is cancelled, a file of another program is reported
        Files.writeString(invoicesDir.resolve("2026-11-20 Max Mustermann Beispielkunde Rechnung 999 für 2026-10.pdf"),
                "not a PDF");
        InvoiceService.ExistingInvoices existing = service.findExisting(TestData.customer(), read.period());
        assertThat(existing.notCancelled()).isEmpty();
        assertThat(existing.cancelled()).containsExactly(new InvoiceService.CancelledInvoice("302", "303"));
        assertThat(existing.unreadable()).singleElement().extracting(InvoiceService.UnreadableFile::location)
                .asString().endsWith("Rechnung 999 für 2026-10.pdf");
        InvoiceService.CancellationSearch search = service.findCancellation(service.loadInvoice("302"));
        assertThat(search.cancellation()).map(InvoiceService.StoredFileContent::location).contains(stored);
    }

    @Test
    void anOwnTemplateWithoutAPartForCancellationsFailsTheTextCheck() throws Exception {
        String builtIn;
        try (InputStream in = ZugferdInvoiceCodec.class.getResourceAsStream("/templates/invoice.ftlh")) {
            builtIn = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        // a template from before cancellations: always "Rechnung", no reference to the cancelled invoice
        String withoutCancellationPart = builtIn
                .replaceAll("(?s)<#--.*?-->", "")
                .replace("invoice.cancellation?then(\"Stornorechnung\", \"Rechnung\")", "\"Rechnung\"")
                .replaceAll("(?s)<#if invoice.cancellation>.*?<#elseif ", "<#if ")
                .replaceAll("(?s)<#if invoice.cancellation>.*?<#else>(.*?)</#if>", "$1");
        assertThat(withoutCancellationPart).doesNotContain("cancellation").doesNotContain("precedingInvoice");
        Path template = Files.writeString(tempDir.resolve("old.ftlh"), withoutCancellationPart);
        InvoiceService service = service(template);
        service.generate(service.prepare(TestData.request("37.5"), false));
        PreparedInvoice cancellation = service.prepareCancellation(service.loadInvoice("302"), TestData.customer(),
                TestData.CANCELLATION_DATE, null, false);

        assertThatThrownBy(() -> service.generate(cancellation))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessageContaining("\"302\"")
                .hasMessageContaining("part for cancellations");
        assertThat(Files.readString(counter).trim()).isEqualTo("303");
    }
}
