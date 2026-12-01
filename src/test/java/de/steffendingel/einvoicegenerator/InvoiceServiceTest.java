package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.archive.InvoiceArchive;
import de.steffendingel.einvoicegenerator.einvoice.EInvoiceReader;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.model.ValidationResult;
import de.steffendingel.einvoicegenerator.numbering.InvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.PdfAValidator;
import de.steffendingel.einvoicegenerator.pdf.PdfPageAppender;
import de.steffendingel.einvoicegenerator.pdf.PdfTextVerifier;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The flow of {@link InvoiceService} with simple stand-ins for the steps, so that every failure can be
 * provoked. The real implementations are tested in {@link InvoiceServiceIntegrationTest}.
 */
class InvoiceServiceTest {

    private static final Timesheet TIMESHEET = new Timesheet("ts.pdf", "Stundennachweis 10/2026", "TS".getBytes());

    /** Invoice counter in memory. */
    static final class Numbers implements InvoiceNumberSource {
        long next = 302;

        @Override
        public String peekNext() {
            return String.valueOf(next);
        }

        @Override
        public void markUsed(String number) throws IOException {
            if (!number.equals(peekNext())) {
                throw new IOException("unexpected number " + number);
            }
            next++;
        }
    }

    /**
     * Archive in memory: file name → content; dry runs separately. Finds the files whose names contain the
     * customer ID; the period is not looked at.
     */
    static class Archive implements InvoiceArchive {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Map<String, byte[]> dryRuns = new LinkedHashMap<>();

        @Override
        public List<String> find(Customer customer, BillingPeriod period) {
            return files.keySet().stream().filter(name -> name.contains(customer.id())).toList();
        }

        @Override
        public List<String> find(BillingPeriod period) {
            return List.copyOf(files.keySet());
        }

        @Override
        public StoredFile read(String location) throws IOException {
            if (!files.containsKey(location)) {
                throw new NoSuchFileException(location);
            }
            return new StoredFile(location, files.get(location));
        }

        @Override
        public String store(Invoice invoice, byte[] eInvoice) {
            String name = invoice.number() + "_" + invoice.customer().id() + ".pdf";
            files.put(name, eInvoice);
            return name;
        }

        @Override
        public String storeDryRun(Invoice invoice, byte[] eInvoice) {
            String name = invoice.number() + "_" + invoice.customer().id() + "-dry-run.pdf";
            dryRuns.put(name, eInvoice);
            return name;
        }

        @Override
        public StoredFile load(String number) throws IOException {
            List<String> names = files.keySet().stream().filter(name -> name.startsWith(number + "_")).toList();
            if (names.size() != 1) {
                throw new IOException(names.size() + " invoices with number " + number);
            }
            return new StoredFile(names.get(0), files.get(names.get(0)));
        }
    }

    private final Numbers numbers = new Numbers();
    private final Archive archive = new Archive();
    private final List<Step> completed = new ArrayList<>();

    private PdfTextVerifier textVerifier = (pdf, expected) -> ValidationResult.valid("text ok");
    private InvoiceFormat format = InvoiceFormat.defaults();
    private PdfPageAppender appender = (base, attachments) -> concat(base, attachments.toArray(byte[][]::new));
    private PdfAValidator pdfAValidator = pdf -> ValidationResult.valid("PDF/A-3b compliant");
    private de.steffendingel.einvoicegenerator.einvoice.EInvoiceValidator eInvoiceValidator =
            eInvoice -> ValidationResult.valid("valid e-invoice");
    private EInvoiceReader reader = eInvoice -> TestData.storedInvoice();

    private InvoiceService service() {
        return new InvoiceService(numbers, new InvoiceCalculator(TestData.seller()),
                (invoice, labels) -> "<html>" + invoice.number() + " " + labels + "</html>",
                xhtml -> ("PDF[" + xhtml + "]").getBytes(StandardCharsets.UTF_8),
                textVerifier, format, appender, pdfAValidator,
                (invoice, timesheets) -> ("<xml>" + invoice.number() + "</xml>").getBytes(StandardCharsets.UTF_8),
                (pdf, xml) -> concat(pdf, xml),
                eInvoiceValidator, archive, reader);
    }

    private Invoice prepared() throws IOException {
        return service().prepare(TestData.request("37.5"));
    }

    @Test
    void prepareTakesTheNextNumberWithoutUsingItUp() throws IOException {
        Invoice invoice = prepared();

        assertThat(invoice.number()).isEqualTo("302");
        assertThat(invoice.grossAmount()).isEqualByComparingTo("4239.38");
        assertThat(numbers.peekNext()).isEqualTo("302");
    }

    @Test
    void generateRunsAllStepsInOrderAndUsesUpTheNumber() throws Exception {
        String stored = service().generate(prepared(), List.of(TIMESHEET), completed::add);

        assertThat(completed).containsExactly(Step.values());
        assertThat(stored).isEqualTo("302_beispiel.pdf");
        assertThat(new String(archive.files.get(stored), StandardCharsets.UTF_8))
                .isEqualTo("PDF[<html>302 [Stundennachweis 10/2026]</html>]TS<xml>302</xml>");
        assertThat(numbers.peekNext()).isEqualTo("303");
    }

    @Nested
    class DryRun {

        @Test
        void createsTheSameEInvoiceAsTheRealRunButKeepsTheNumber() throws Exception {
            String dryRun = service().generateDryRun(prepared(), List.of(TIMESHEET), completed::add);

            assertThat(completed).containsExactly(Step.CALCULATE_INVOICE, Step.FILL_TEMPLATE, Step.RENDER_PDF,
                    Step.CHECK_TEXT, Step.APPEND_TIMESHEETS, Step.CHECK_PDF_A, Step.CREATE_XML, Step.EMBED_XML,
                    Step.VALIDATE_E_INVOICE, Step.STORE_INVOICE);
            assertThat(dryRun).isEqualTo("302_beispiel-dry-run.pdf");
            assertThat(archive.files).isEmpty();
            assertThat(numbers.peekNext()).isEqualTo("302");

            String stored = service().generate(prepared(), List.of(TIMESHEET), null);

            assertThat(archive.files.get(stored)).isEqualTo(archive.dryRuns.get(dryRun));
        }

        @Test
        void worksWithoutTimesheetsAndProgressListener() throws Exception {
            assertThat(service().generateDryRun(prepared(), null, null)).isEqualTo("302_beispiel-dry-run.pdf");
        }

        @Test
        void runsAllChecks() throws Exception {
            eInvoiceValidator = eInvoice -> ValidationResult.invalid("check failed", List.of("problem"));
            Invoice invoice = prepared();

            assertThatThrownBy(() -> service().generateDryRun(invoice, List.of(TIMESHEET), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class,
                            e -> assertThat(e.step()).isEqualTo(Step.VALIDATE_E_INVOICE));
            assertThat(archive.dryRuns).isEmpty();
        }

        @Test
        void refusesANumberThatIsNoLongerTheNextOne() throws Exception {
            Invoice invoice = prepared();
            numbers.next = 303;

            assertThatThrownBy(() -> service().generateDryRun(invoice, List.of(), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class,
                            e -> assertThat(e.step()).isEqualTo(Step.CALCULATE_INVOICE));
            assertThat(archive.dryRuns).isEmpty();
        }
    }

    @Test
    void generateWorksWithoutTimesheetsAndProgressListener() throws Exception {
        assertThat(service().generate(prepared(), List.of(), null)).isEqualTo("302_beispiel.pdf");
    }

    @Test
    void checksForTheInvoiceNumberAndTheTotalInTheText() throws Exception {
        List<String> checked = new ArrayList<>();
        textVerifier = (pdf, expected) -> {
            checked.addAll(expected);
            return ValidationResult.valid("ok");
        };

        service().generate(prepared(), List.of(), null);

        assertThat(checked).containsExactly("302", "4.239,38 €");
    }

    @Test
    void checksForTheTotalInTheConfiguredFormat() throws Exception {
        List<String> checked = new ArrayList<>();
        textVerifier = (pdf, expected) -> {
            checked.addAll(expected);
            return ValidationResult.valid("ok");
        };
        format = new InvoiceFormat(null, null, null, "EUR #,##0.00", null, null, ".", ",");

        service().generate(prepared(), List.of(), null);

        assertThat(checked).containsExactly("302", "EUR 4,239.38");
    }

    @Nested
    class WhenAStepFails {

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = Step.class, names = {"CHECK_TEXT", "CHECK_PDF_A", "VALIDATE_E_INVOICE"})
        void aFailedCheckStoresNothingAndKeepsTheNumber(Step failingStep) throws IOException {
            ValidationResult invalid = ValidationResult.invalid("check failed", List.of("problem 1", "problem 2"));
            switch (failingStep) {
                case CHECK_TEXT -> textVerifier = (pdf, expected) -> invalid;
                case CHECK_PDF_A -> pdfAValidator = pdf -> invalid;
                default -> eInvoiceValidator = eInvoice -> invalid;
            }
            Invoice invoice = prepared();

            assertThatThrownBy(() -> service().generate(invoice, List.of(TIMESHEET), completed::add))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class, e -> {
                        assertThat(e.step()).isEqualTo(failingStep);
                        assertThat(e.getMessage()).isEqualTo(failingStep.number() + " check failed");
                        assertThat(e.problems()).containsExactly("problem 1", "problem 2");
                    });
            assertThat(completed).doesNotContain(failingStep).doesNotContain(Step.STORE_INVOICE);
            assertThat(archive.files).isEmpty();
            assertThat(numbers.peekNext()).isEqualTo("302");
        }

        @Test
        void anExceptionInAStepNamesTheStep() throws IOException {
            appender = (base, attachments) -> {
                throw new IOException("attachment 1 is password-protected");
            };
            Invoice invoice = prepared();

            assertThatThrownBy(() -> service().generate(invoice, List.of(TIMESHEET), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class, e -> {
                        assertThat(e.step()).isEqualTo(Step.APPEND_TIMESHEETS);
                        assertThat(e.getMessage()).isEqualTo("⑤ attachment 1 is password-protected");
                    });
            assertThat(archive.files).isEmpty();
        }

        @Test
        void refusesANumberThatIsNoLongerTheNextOne() throws Exception {
            Invoice invoice = prepared();
            numbers.next = 303; // another invoice was created in the meantime

            assertThatThrownBy(() -> service().generate(invoice, List.of(), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class, e -> {
                        assertThat(e.step()).isEqualTo(Step.CALCULATE_INVOICE);
                        assertThat(e.getMessage()).contains("302 is no longer the next number (now 303)");
                    });
            assertThat(archive.files).isEmpty();
        }
    }

    @Nested
    class Timesheets {

        @Test
        void checkAppendsOnTrialAndValidates() throws IOException {
            List<byte[]> validated = new ArrayList<>();
            pdfAValidator = pdf -> {
                validated.add(pdf);
                return ValidationResult.valid("PDF/A-3b compliant");
            };

            assertThat(service().checkTimesheet(TIMESHEET).valid()).isTrue();
            assertThat(new String(validated.get(0), StandardCharsets.UTF_8)).startsWith("PDF[").endsWith("TS");
        }

        @Test
        void checkReportsATimesheetThatCannotBeAppended() throws IOException {
            appender = (base, attachments) -> {
                throw new IOException("attachment 1 is password-protected");
            };

            ValidationResult result = service().checkTimesheet(TIMESHEET);

            assertThat(result.valid()).isFalse();
            assertThat(result.problems()).containsExactly("attachment 1 is password-protected");
        }
    }

    /**
     * Reading stored files back: the content of each file names the {@link StoredInvoice} that the reader returns
     * for it; unknown content cannot be read.
     */
    @Nested
    class StoredFiles {

        private final Map<String, StoredInvoice> contents = new LinkedHashMap<>();
        private final BillingPeriod period = TestData.invoice().period();

        @BeforeEach
        void readByContent() {
            reader = eInvoice -> {
                StoredInvoice invoice = contents.get(new String(eInvoice, StandardCharsets.UTF_8));
                if (invoice == null) {
                    throw new IOException("the PDF contains no e-invoice XML");
                }
                return invoice;
            };
        }

        private void store(String name, StoredInvoice invoice) {
            contents.put(name, invoice);
            archive.files.put(name, name.getBytes(StandardCharsets.UTF_8));
        }

        @Test
        void findExistingFindsNothingWithoutFiles() throws IOException {
            assertThat(service().findExisting(TestData.customer(), period))
                    .isEqualTo(new InvoiceService.ExistingInvoices(List.of(), List.of(), List.of()));
        }

        @Test
        void findExistingReportsAnInvoiceThatIsNotCancelled() throws IOException {
            store("302_beispiel.pdf", TestData.storedInvoice("302"));
            store("303_muster.pdf", TestData.storedInvoice("303"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("302_beispiel.pdf"), List.of(), List.of()));
        }

        @Test
        void findExistingSortsOutCancelledInvoices() throws IOException {
            store("302_beispiel.pdf", TestData.storedInvoice("302"));
            store("310_beispiel.pdf", TestData.storedCancellation("310", "302"));
            store("311_beispiel.pdf", TestData.storedInvoice("311"));
            store("312_beispiel.pdf", TestData.storedInvoice("312"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("311_beispiel.pdf", "312_beispiel.pdf"),
                            List.of(new InvoiceService.CancelledInvoice("302", "310")), List.of()));
        }

        @Test
        void findExistingIgnoresCancellationsOfOtherInvoices() throws IOException {
            store("302_beispiel.pdf", TestData.storedInvoice("302"));
            store("310_beispiel.pdf", TestData.storedCancellation("310", "299"));

            assertThat(service().findExisting(TestData.customer(), period).notCancelled())
                    .containsExactly("302_beispiel.pdf");
        }

        @Test
        void findExistingReportsFilesThatCannotBeRead() throws IOException {
            archive.files.put("301_beispiel.pdf", "not an e-invoice".getBytes(StandardCharsets.UTF_8));
            store("302_beispiel.pdf", TestData.storedInvoice("302"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("302_beispiel.pdf"), List.of(),
                            List.of(new InvoiceService.UnreadableFile("301_beispiel.pdf",
                                    "the PDF contains no e-invoice XML"))));
        }

        @Test
        void findCancellationFindsItAlsoForAnotherCustomer() throws IOException {
            store("302_beispiel.pdf", TestData.storedInvoice("302"));
            store("310_umbenannt.pdf", TestData.storedCancellation("310", "302"));

            InvoiceService.CancellationSearch search = service().findCancellation(TestData.storedInvoice("302"));

            assertThat(search.cancellation()).contains(
                    new InvoiceService.StoredFileContent("310_umbenannt.pdf", TestData.storedCancellation("310", "302")));
            assertThat(search.unreadable()).isEmpty();
        }

        @Test
        void findCancellationFindsNothingForAnInvoiceThatIsNotCancelled() throws IOException {
            store("302_beispiel.pdf", TestData.storedInvoice("302"));
            store("310_beispiel.pdf", TestData.storedCancellation("310", "299"));
            archive.files.put("311_beispiel.pdf", "broken".getBytes(StandardCharsets.UTF_8));

            InvoiceService.CancellationSearch search = service().findCancellation(TestData.storedInvoice("302"));

            assertThat(search.cancellation()).isEmpty();
            assertThat(search.unreadable()).containsExactly(
                    new InvoiceService.UnreadableFile("311_beispiel.pdf", "the PDF contains no e-invoice XML"));
        }

        @Test
        void aFileThatDisappearsIsReportedAsUnreadable() throws IOException {
            InvoiceArchive vanishing = new Archive() {
                @Override
                public List<String> find(BillingPeriod period) {
                    return List.of("weg.pdf");
                }
            };
            InvoiceService service = new InvoiceService(numbers, new InvoiceCalculator(TestData.seller()),
                    (invoice, labels) -> "", xhtml -> new byte[0], textVerifier, format, appender, pdfAValidator,
                    (invoice, timesheets) -> new byte[0], (pdf, xml) -> pdf, eInvoiceValidator, vanishing, reader);

            assertThat(service.findCancellation(TestData.storedInvoice()).unreadable())
                    .containsExactly(new InvoiceService.UnreadableFile("weg.pdf", "weg.pdf"));
        }
    }

    @Nested
    class Cancellation {

        private Invoice preparedCancellation() throws IOException {
            numbers.next = 310;
            return service().prepareCancellation(TestData.storedInvoice(), TestData.customer(),
                    TestData.CANCELLATION_DATE, "Falscher Stundensatz");
        }

        @Test
        void prepareTakesTheNextNumberWithoutUsingItUp() throws IOException {
            Invoice cancellation = preparedCancellation();

            assertThat(cancellation.isCancellation()).isTrue();
            assertThat(cancellation.number()).isEqualTo("310");
            assertThat(cancellation.grossAmount()).isEqualByComparingTo("-4239.38");
            assertThat(cancellation.cancellationReason()).isEqualTo("Falscher Stundensatz");
            assertThat(numbers.peekNext()).isEqualTo("310");
        }

        @Test
        void prepareRejectsTheCancellationOfACancellation() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> service().prepareCancellation(TestData.storedCancellation(), TestData.customer(),
                            TestData.CANCELLATION_DATE, null))
                    .withMessageContaining("is itself a cancellation");
        }

        @Test
        void generateSkipsTheTimesheetsAndUsesUpTheNumber() throws Exception {
            appender = (base, attachments) -> {
                throw new AssertionError("a cancellation has no timesheets to append");
            };

            String stored = service().generate(preparedCancellation(), List.of(), completed::add);

            assertThat(completed).containsExactly(Step.CALCULATE_INVOICE, Step.FILL_TEMPLATE, Step.RENDER_PDF,
                    Step.CHECK_TEXT, Step.CHECK_PDF_A, Step.CREATE_XML, Step.EMBED_XML, Step.VALIDATE_E_INVOICE,
                    Step.STORE_INVOICE, Step.INCREMENT_NUMBER);
            assertThat(new String(archive.files.get(stored), StandardCharsets.UTF_8))
                    .isEqualTo("PDF[<html>310 []</html>]<xml>310</xml>");
            assertThat(numbers.peekNext()).isEqualTo("311");
        }

        @Test
        void dryRunSkipsTheTimesheetsAndKeepsTheNumber() throws Exception {
            service().generateDryRun(preparedCancellation(), null, completed::add);

            assertThat(completed).containsExactly(Step.CALCULATE_INVOICE, Step.FILL_TEMPLATE, Step.RENDER_PDF,
                    Step.CHECK_TEXT, Step.CHECK_PDF_A, Step.CREATE_XML, Step.EMBED_XML, Step.VALIDATE_E_INVOICE,
                    Step.STORE_INVOICE);
            assertThat(archive.dryRuns).hasSize(1);
            assertThat(numbers.peekNext()).isEqualTo("310");
        }

        @Test
        void refusesTimesheets() throws Exception {
            Invoice cancellation = preparedCancellation();

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> service().generate(cancellation, List.of(TIMESHEET), completed::add))
                    .withMessage("a cancellation has no timesheets");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> service().generateDryRun(cancellation, List.of(TIMESHEET), completed::add));
            assertThat(completed).isEmpty();
            assertThat(archive.files).isEmpty();
            assertThat(archive.dryRuns).isEmpty();
        }

        @Test
        void checksForItsNumberTheCancelledInvoiceAndTheNegativeTotal() throws Exception {
            List<String> checked = new ArrayList<>();
            textVerifier = (pdf, expected) -> {
                checked.addAll(expected);
                return ValidationResult.valid("ok");
            };

            service().generate(preparedCancellation(), List.of(), null);

            assertThat(checked).containsExactly("310", "302", "-4.239,38 €");
        }

        @Test
        void aFailedTextCheckHintsAtTheCancellationPartOfTheTemplate() throws Exception {
            textVerifier = (pdf, expected) -> ValidationResult.invalid("expected text missing in PDF",
                    List.of("missing text: \"302\""));
            Invoice cancellation = preparedCancellation();

            assertThatThrownBy(() -> service().generate(cancellation, List.of(), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class, e -> {
                        assertThat(e.step()).isEqualTo(Step.CHECK_TEXT);
                        assertThat(e.problems()).hasSize(2).first().isEqualTo("missing text: \"302\"");
                        assertThat(e.problems().get(1)).contains("part for cancellations", "<#if invoice.cancellation>");
                    });
            assertThat(archive.files).isEmpty();
        }

        @Test
        void aFailedTextCheckOfAnInvoiceHasNoHint() throws Exception {
            textVerifier = (pdf, expected) -> ValidationResult.invalid("expected text missing in PDF",
                    List.of("missing text: \"302\""));
            Invoice invoice = prepared();

            assertThatThrownBy(() -> service().generate(invoice, List.of(), null))
                    .isInstanceOfSatisfying(InvoiceGenerationException.class,
                            e -> assertThat(e.problems()).containsExactly("missing text: \"302\""));
        }
    }

    @Nested
    class LoadInvoice {

        @Test
        void readsTheStoredInvoiceWithThisNumber() throws Exception {
            service().generate(prepared(), List.of(), null);
            List<String> read = new ArrayList<>();
            reader = eInvoice -> {
                read.add(new String(eInvoice, StandardCharsets.UTF_8));
                return TestData.storedInvoice();
            };

            assertThat(service().loadInvoice("302")).isEqualTo(TestData.storedInvoice());
            assertThat(read).containsExactly(new String(archive.files.get("302_beispiel.pdf"), StandardCharsets.UTF_8));
        }

        @Test
        void reportsAnArchiveError() {
            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("0 invoices with number 302");
        }

        @Test
        void namesTheFileThatCannotBeRead() throws Exception {
            service().generate(prepared(), List.of(), null);
            reader = eInvoice -> {
                throw new IOException("the PDF contains no e-invoice XML");
            };

            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("cannot read 302_beispiel.pdf: the PDF contains no e-invoice XML");
        }

        @Test
        void refusesAFileWhoseXmlHasAnotherNumber() throws Exception {
            service().generate(prepared(), List.of(), null);
            archive.files.put("303_beispiel.pdf", archive.files.remove("302_beispiel.pdf"));

            assertThatThrownBy(() -> service().loadInvoice("303"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("303_beispiel.pdf contains invoice number 302, not 303");
        }
    }

    private static byte[] concat(byte[] first, byte[]... rest) {
        StringBuilder result = new StringBuilder(new String(first, StandardCharsets.UTF_8));
        for (byte[] part : rest) {
            result.append(new String(part, StandardCharsets.UTF_8));
        }
        return result.toString().getBytes(StandardCharsets.UTF_8);
    }
}
