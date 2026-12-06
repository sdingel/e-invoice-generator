package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.archive.FileInvoiceArchive;
import de.steffendingel.einvoicegenerator.einvoice.MustangValidator;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdInvoiceReader;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlEmbedder;
import de.steffendingel.einvoicegenerator.einvoice.ZugferdXmlGenerator;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.html.FreemarkerHtmlRenderer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.numbering.FileInvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfBoxTextVerifier;
import de.steffendingel.einvoicegenerator.pdf.VeraPdfValidator;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link InvoiceService} with all real implementations, files in a temporary directory. */
class InvoiceServiceIntegrationTest {

    @TempDir
    Path tempDir;

    private Path counter;
    private Path invoicesDir;
    private OpenHtmlToPdfConverter converter;

    @BeforeEach
    void createCounter() throws Exception {
        counter = Files.writeString(tempDir.resolve("invoice-counter"), "302\n");
        invoicesDir = tempDir.resolve("invoices");
        converter = new OpenHtmlToPdfConverter(null);
    }

    private InvoiceService service(FreemarkerHtmlRenderer renderer) throws Exception {
        return new InvoiceService(new FileInvoiceNumberSource(counter),
                new InvoiceCalculator(TestData.seller()), renderer, converter,
                new PdfBoxTextVerifier(), DisplayFormat.defaults(), new PdfBoxPageAppender(), new VeraPdfValidator(),
                new ZugferdXmlGenerator(), new ZugferdXmlEmbedder(), new MustangValidator(),
                new FileInvoiceArchive(invoicesDir, null), new ZugferdInvoiceReader());
    }

    @Test
    void createsAValidEInvoiceFileAndIncrementsTheCounter() throws Exception {
        InvoiceService service = service(new FreemarkerHtmlRenderer());
        Timesheet timesheet = new Timesheet("stundennachweis-2026-10.pdf", "Stundennachweis 10/2026", converter.convert(
                "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Nachweis</title></head>"
                        + "<body style=\"font-family: Carlito\"><p>Stundennachweis 10/2026</p></body></html>"));

        assertThat(service.checkTimesheet(timesheet).valid()).isTrue();
        Invoice invoice = service.prepare(TestData.request("37.5"));
        List<Step> completed = new ArrayList<>();
        String stored = service.generate(invoice, List.of(timesheet), completed::add);

        assertThat(completed).containsExactly(Step.values());
        assertThat(Path.of(stored)).isEqualTo(
                invoicesDir.resolve("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf"));
        assertThat(new MustangValidator().validate(Files.readAllBytes(Path.of(stored))).valid()).isTrue();
        assertThat(Files.readString(counter).trim()).isEqualTo("303");
        assertThat(service.findExisting(invoice.customer(), invoice.period()).notCancelled()).containsExactly(stored);

        // Round trip: the stored invoice is read back from its XML
        StoredInvoice read = service.loadInvoice("302");

        assertThat(read.typeCode()).isEqualTo("380");
        assertThat(read.number()).isEqualTo(invoice.number());
        assertThat(read.invoiceDate()).isEqualTo(invoice.invoiceDate());
        assertThat(read.period()).isEqualTo(invoice.period());
        assertThat(read.hours()).isEqualByComparingTo(invoice.hours());
        assertThat(read.hourlyRate()).isEqualByComparingTo(invoice.hourlyRate());
        assertThat(read.vatRate()).isEqualByComparingTo(invoice.vatRate());
        assertThat(read.currency()).isEqualTo(invoice.currency());
        assertThat(read.netAmount()).isEqualTo(invoice.netAmount());
        assertThat(read.vatAmount()).isEqualTo(invoice.vatAmount());
        assertThat(read.grossAmount()).isEqualTo(invoice.grossAmount());
        assertThat(read.references()).isEqualTo(invoice.references());
        assertThat(read.buyerName()).isEqualTo(invoice.customer().name());
        assertThat(read.buyerAddress()).isEqualTo(invoice.customer().address());
        assertThat(read.precedingInvoice()).isNull();
    }

    @Test
    void cancelsAStoredInvoiceWithAValidEInvoiceThatIsReadBack() throws Exception {
        InvoiceService service = service(new FreemarkerHtmlRenderer());
        service.generate(service.prepare(TestData.request("37.5")), List.of(), null);
        assertThat(service.findCancellation(service.loadInvoice("302")).cancellation()).isEmpty();

        Invoice cancellation = service.prepareCancellation(service.loadInvoice("302"), TestData.customer(),
                TestData.CANCELLATION_DATE, "Falscher Stundensatz");
        List<Step> completed = new ArrayList<>();
        String stored = service.generate(cancellation, List.of(), completed::add);

        assertThat(completed).doesNotContain(Step.APPEND_TIMESHEETS).contains(Step.INCREMENT_NUMBER);
        assertThat(Path.of(stored)).isEqualTo(
                invoicesDir.resolve("2026-12-01 Max Mustermann Beispielkunde Stornorechnung 303 für 2026-10.pdf"));
        byte[] eInvoice = Files.readAllBytes(Path.of(stored));
        assertThat(new MustangValidator().validate(eInvoice).valid()).isTrue();
        assertThat(Files.readString(counter).trim()).isEqualTo("304");
        try (PDDocument document = Loader.loadPDF(eInvoice)) {
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Stornorechnung Nr. 303");
            assertThat(new PDFTextStripper().getText(document))
                    .contains("Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig storniert.")
                    .contains("Grund der Stornierung: Falscher Stundensatz")
                    .contains("-4.239,38 €")
                    .doesNotContain("Gutschrift");
        }

        StoredInvoice read = service.loadInvoice("303");

        assertThat(read.isCancellation()).isTrue();
        assertThat(read.precedingInvoice()).isEqualTo(cancellation.precedingInvoice());
        assertThat(read.hours()).isEqualByComparingTo("-37.5");
        assertThat(read.grossAmount()).isEqualTo(cancellation.grossAmount());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> service.prepareCancellation(read, TestData.customer(), TestData.CANCELLATION_DATE,
                        null))
                .withMessage("invoice 303 is itself a cancellation of invoice 302 and cannot be cancelled");

        // The checks read the stored files back: the invoice is cancelled, a file of another program is reported
        Files.writeString(invoicesDir.resolve("2026-11-20 Max Mustermann Beispielkunde Rechnung 999 für 2026-10.pdf"),
                "not a PDF");
        InvoiceService.ExistingInvoices existing = service.findExisting(TestData.customer(), cancellation.period());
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
        try (InputStream in = FreemarkerHtmlRenderer.class.getResourceAsStream("/templates/invoice.ftlh")) {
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
        InvoiceService service = service(new FreemarkerHtmlRenderer(template, null));
        service.generate(service.prepare(TestData.request("37.5")), List.of(), null);
        Invoice cancellation = service.prepareCancellation(service.loadInvoice("302"), TestData.customer(),
                TestData.CANCELLATION_DATE, null);

        assertThatThrownBy(() -> service.generate(cancellation, List.of(), null))
                .isInstanceOfSatisfying(InvoiceGenerationException.class, e -> {
                    assertThat(e.step()).isEqualTo(Step.CHECK_TEXT);
                    assertThat(e.problems()).anySatisfy(problem -> assertThat(problem).contains("\"302\""))
                            .anySatisfy(problem -> assertThat(problem).contains("part for cancellations"));
                });
        assertThat(Files.readString(counter).trim()).isEqualTo("303");
    }
}
