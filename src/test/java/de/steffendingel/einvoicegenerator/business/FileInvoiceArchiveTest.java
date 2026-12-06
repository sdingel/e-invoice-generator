package de.steffendingel.einvoicegenerator.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileInvoiceArchiveTest {

    private static final byte[] CONTENT = "%PDF-1.7 e-invoice".getBytes();
    private static final String FILE_NAME = "2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf";
    private static final String DRY_RUN_NAME =
            "2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10-dry-run.pdf";

    @TempDir
    Path tempDir;

    /** Output directory of the archive; created by the archive when the first invoice is stored. */
    private Path invoicesDir;

    @BeforeEach
    void resolveInvoicesDir() {
        invoicesDir = tempDir.resolve("invoices");
    }

    private static PreparedInvoice invoice(String number, LocalDate invoiceDate, YearMonth period) {
        return TestData.prepared(TestData.request(TestData.customer(), BillingPeriod.of(period), invoiceDate), number);
    }

    private FileInvoiceArchive archive() {
        return new FileInvoiceArchive(invoicesDir, null);
    }

    @Test
    void refusesAFileAsDirectoryAndShowsTheTemplatesWithTheDefaults() throws IOException {
        Path file = Files.writeString(invoicesDir, "not a directory");

        assertThatIllegalArgumentException().isThrownBy(() -> new FileInvoiceArchive(file, null, null))
                .withMessageContaining("the invoice directory is a file");
        FileInvoiceArchive defaults = new FileInvoiceArchive(tempDir.resolve("new"), null, null);
        assertThat(defaults.directory()).isEqualTo(tempDir.resolve("new").toAbsolutePath());
        assertThat(defaults.fileNameTemplate()).isEqualTo(FileNameTemplate.DEFAULT);
        assertThat(defaults.cancellationFileNameTemplate()).isEqualTo(FileNameTemplate.CANCELLATION_DEFAULT);
    }

    @Nested
    class Store {

        @Test
        void writesTheFileUnderTheTemplateName() throws IOException {
            String stored = archive().store(TestData.prepared(), CONTENT);

            Path file = invoicesDir.resolve(FILE_NAME);
            assertThat(stored).isEqualTo(file.toString());
            assertThat(file).hasBinaryContent(CONTENT);
        }

        @Test
        void neverOverwritesAnExistingInvoice() throws IOException {
            archive().store(TestData.prepared(), CONTENT);

            assertThatThrownBy(() -> archive().store(TestData.prepared(), "other".getBytes()))
                    .isInstanceOf(FileAlreadyExistsException.class)
                    .hasMessageContaining("not overwritten");
            assertThat(invoicesDir.resolve(FILE_NAME)).hasBinaryContent(CONTENT);
        }

        @Test
        void refusesAnInvoiceNumberThatIsAlreadyUsed() throws IOException {
            String first = archive().store(TestData.prepared(), CONTENT);
            // e.g. after the counter file was reset: same number, other date → other file name
            PreparedInvoice sameNumber = invoice("302", LocalDate.of(2026, 12, 1), YearMonth.of(2026, 11));

            assertThatThrownBy(() -> archive().store(sameNumber, CONTENT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("invoice number 302 is already used: " + first)
                    .hasMessageContaining("counter file");
        }

        @Test
        void acceptsOtherNumbersEvenIfOneIsAPrefixOfTheOther() throws IOException {
            archive().store(TestData.prepared(), CONTENT);

            archive().store(invoice("30", LocalDate.of(2026, 12, 1), YearMonth.of(2026, 11)), CONTENT);
            archive().store(invoice("3020", LocalDate.of(2026, 12, 2), YearMonth.of(2026, 11)), CONTENT);

            try (Stream<Path> files = Files.list(invoicesDir)) {
                assertThat(files).hasSize(3);
            }
        }

        @Test
        void leavesNoTemporaryFiles() throws IOException {
            archive().store(TestData.prepared(), CONTENT);

            try (Stream<Path> files = Files.list(invoicesDir)) {
                assertThat(files).extracting(file -> file.getFileName().toString()).containsExactly(FILE_NAME);
            }
        }

        @Test
        void rejectsAnInvalidTemplateRightAway() {
            assertThatIllegalArgumentException().isThrownBy(() -> new FileInvoiceArchive(tempDir, "{datum}.pdf"));
        }
    }

    @Nested
    class DryRun {

        @Test
        void writesTheFileWithTheSuffixBeforeTheExtension() throws IOException {
            String stored = archive().storeDryRun(TestData.prepared(), CONTENT);

            assertThat(stored).isEqualTo(invoicesDir.resolve(DRY_RUN_NAME).toString());
            assertThat(invoicesDir.resolve(DRY_RUN_NAME)).hasBinaryContent(CONTENT);
            try (Stream<Path> files = Files.list(invoicesDir)) {
                assertThat(files).hasSize(1); // no temporary files
            }
        }

        @Test
        void keepsAnUppercaseExtension() throws IOException {
            String stored = new FileInvoiceArchive(invoicesDir, "Rechnung {number}.PDF")
                    .storeDryRun(TestData.prepared(), CONTENT);

            assertThat(stored).isEqualTo(invoicesDir.resolve("Rechnung 302-dry-run.PDF").toString());
        }

        @Test
        void replacesAnEarlierDryRun() throws IOException {
            archive().storeDryRun(TestData.prepared(), "earlier".getBytes());

            archive().storeDryRun(TestData.prepared(), CONTENT);

            assertThat(invoicesDir.resolve(DRY_RUN_NAME)).hasBinaryContent(CONTENT);
        }

        @Test
        void isAllowedAfterTheRealInvoice() throws IOException {
            archive().store(TestData.prepared(), CONTENT);

            archive().storeDryRun(TestData.prepared(), CONTENT);

            assertThat(invoicesDir.resolve(DRY_RUN_NAME)).exists();
            assertThat(invoicesDir.resolve(FILE_NAME)).exists();
        }

        @Test
        void doesNotBlockTheRealInvoice() throws IOException {
            archive().storeDryRun(TestData.prepared(), "dry run".getBytes());

            assertThat(archive().find(TestData.customer(), TestData.invoice().period())).isEmpty();
            assertThat(archive().find(TestData.invoice().period())).isEmpty();
            String stored = archive().store(TestData.prepared(), CONTENT);

            assertThat(Path.of(stored)).hasBinaryContent(CONTENT);
            assertThat(invoicesDir.resolve(DRY_RUN_NAME)).hasBinaryContent("dry run".getBytes());
        }

        @Test
        void doesNotBlockTheRealInvoiceWithAnUppercaseExtension() throws IOException {
            FileInvoiceArchive archive = new FileInvoiceArchive(invoicesDir, "{number} {customerId} {period}.PDF");
            archive.storeDryRun(TestData.prepared(), CONTENT);

            assertThat(archive.find(TestData.customer(), TestData.invoice().period())).isEmpty();
            assertThat(archive.store(TestData.prepared(), CONTENT)).endsWith("302 beispiel 2026-10.PDF");
        }
    }

    @Nested
    class Find {

        private final Customer otherCustomer = new Customer("muster", "Muster AG", null,
                TestData.customer().address(), "K-0815", null, null, TestData.customer().hourlyRate(), 14,
                TestData.customer().itemName(), null);

        private PreparedInvoice invoiceFor(Customer customer, String number, YearMonth period) {
            return TestData.prepared(TestData.request(customer, BillingPeriod.of(period), LocalDate.of(2026, 11, 2)),
                    number);
        }

        @Test
        void findsNothingWithoutDirectoryOrInvoices() throws IOException {
            assertThat(archive().find(TestData.customer(), TestData.invoice().period())).isEmpty();
            assertThat(archive().find(TestData.invoice().period())).isEmpty();
            Files.createDirectories(invoicesDir);
            assertThat(archive().find(TestData.customer(), TestData.invoice().period())).isEmpty();
            assertThat(archive().find(TestData.invoice().period())).isEmpty();
        }

        @Test
        void findsAnInvoiceForTheSameCustomerAndPeriod() throws IOException {
            String stored = archive().store(TestData.prepared(), CONTENT);

            assertThat(archive().find(TestData.customer(), BillingPeriod.of(YearMonth.of(2026, 10))))
                    .containsExactly(stored);
        }

        @Test
        void ignoresOtherPeriodsAndCustomers() throws IOException {
            archive().store(TestData.prepared(), CONTENT);

            assertThat(archive().find(TestData.customer(), BillingPeriod.of(YearMonth.of(2026, 9)))).isEmpty();
            assertThat(archive().find(otherCustomer, BillingPeriod.of(YearMonth.of(2026, 10)))).isEmpty();
            assertThat(archive().find(BillingPeriod.of(YearMonth.of(2026, 9)))).isEmpty();
        }

        @Test
        void findsAllInvoicesAndCancellationsSortedByName() throws IOException {
            String first = archive().store(TestData.prepared(), CONTENT);
            String cancellation = archive().store(TestData.preparedCancellation(), CONTENT);
            String correction = archive().store(invoice("311", LocalDate.of(2026, 12, 1), YearMonth.of(2026, 10)),
                    CONTENT);
            archive().storeDryRun(invoiceFor(TestData.customer(), "312", YearMonth.of(2026, 10)), CONTENT);

            // "2026-11-02 … Rechnung 302", "2026-12-01 … Rechnung 311", "2026-12-01 … Stornorechnung 310"
            assertThat(archive().find(TestData.customer(), BillingPeriod.of(YearMonth.of(2026, 10))))
                    .containsExactly(first, correction, cancellation);
        }

        @Test
        void byPeriodFindsTheFilesOfAllCustomers() throws IOException {
            String first = archive().store(TestData.prepared(), CONTENT);
            String other = archive().store(invoiceFor(otherCustomer, "303", YearMonth.of(2026, 10)), CONTENT);
            String cancellation = archive().store(TestData.preparedCancellation(), CONTENT);
            archive().store(invoiceFor(otherCustomer, "304", YearMonth.of(2026, 9)), CONTENT);

            assertThat(archive().find(BillingPeriod.of(YearMonth.of(2026, 10))))
                    .containsExactlyInAnyOrder(first, other, cancellation);
        }

        @Test
        void byPeriodFindsAllFilesIfTheTemplatesHaveNoPeriod() throws IOException {
            FileInvoiceArchive archive = new FileInvoiceArchive(invoicesDir, "Rechnung {number}", "Storno {number}");
            String september = archive.store(invoiceFor(TestData.customer(), "301", YearMonth.of(2026, 9)), CONTENT);
            String cancellation = archive.store(TestData.preparedCancellation(), CONTENT);

            assertThat(archive.find(BillingPeriod.of(YearMonth.of(2026, 10))))
                    .containsExactlyInAnyOrder(september, cancellation);
        }

        @Test
        void readsAFoundFile() throws IOException {
            String stored = archive().store(TestData.prepared(), CONTENT);

            assertThat(archive().read(stored)).isEqualTo(new InvoiceArchive.StoredFile(stored, CONTENT));
        }

        @Test
        void reportsAFileThatCannotBeRead() {
            String missing = invoicesDir.resolve("weg.pdf").toString();

            assertThatThrownBy(() -> archive().read(missing)).isInstanceOf(IOException.class);
        }
    }

    @Nested
    class Load {

        @Test
        void loadsTheInvoiceWithThisNumber() throws IOException {
            String stored = archive().store(TestData.prepared(), CONTENT);
            archive().store(invoice("3020", LocalDate.of(2026, 11, 2), YearMonth.of(2026, 10)), "other".getBytes());

            InvoiceArchive.StoredFile file = archive().load("302");

            assertThat(file.location()).isEqualTo(stored);
            assertThat(file.eInvoice()).isEqualTo(CONTENT);
        }

        @Test
        void ignoresDryRuns() throws IOException {
            archive().storeDryRun(TestData.prepared(), "dry run".getBytes());
            assertThatThrownBy(() -> archive().load("302"))
                    .isInstanceOf(NoSuchInvoiceException.class)
                    .hasMessageStartingWith("no invoice with number 302 found");

            String stored = archive().store(TestData.prepared(), CONTENT);
            assertThat(archive().load("302").location()).isEqualTo(stored);
        }

        @Test
        void explainsThatOnlyFilesMatchingTheTemplateAreFound() throws IOException {
            Files.createDirectories(invoicesDir);
            Files.write(invoicesDir.resolve("Rechnung 302.pdf"), CONTENT);

            assertThatThrownBy(() -> archive().load("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("no invoice with number 302 found in " + invoicesDir + ". Only files whose names match"
                            + " the current file name templates are found: " + FileNameTemplate.DEFAULT
                            + " (invoices), " + FileNameTemplate.CANCELLATION_DEFAULT + " (cancellations)");
        }

        @Test
        void findsNothingWithoutDirectory() {
            assertThatThrownBy(() -> archive().load("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessageStartingWith("no invoice with number 302 found in " + invoicesDir);
        }

        @Test
        void namesAllFilesIfThereIsMoreThanOne() throws IOException {
            String first = archive().store(TestData.prepared(), CONTENT);
            // written by hand, e.g. after the counter file was reset: same number, other date
            Path second = invoicesDir.resolve("2026-12-01 Max Mustermann Beispielkunde Rechnung 302 für 2026-11.pdf");
            Files.write(second, CONTENT);

            assertThatThrownBy(() -> archive().load("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("more than one invoice with number 302 found: " + first + ", " + second);
        }
    }

    @Nested
    class Cancellations {

        private static final String CANCELLATION_NAME =
                "2026-12-01 Max Mustermann Beispielkunde Stornorechnung 310 für 2026-10.pdf";

        @Test
        void areStoredUnderTheirOwnTemplate() throws IOException {
            String stored = archive().store(TestData.preparedCancellation(), CONTENT);

            assertThat(stored).isEqualTo(invoicesDir.resolve(CANCELLATION_NAME).toString());
        }

        @Test
        void useTheConfiguredTemplate() throws IOException {
            String stored = new FileInvoiceArchive(invoicesDir, null, "Storno {number} {customerId}")
                    .store(TestData.preparedCancellation(), CONTENT);

            assertThat(stored).isEqualTo(invoicesDir.resolve("Storno 310 beispiel.pdf").toString());
        }

        @Test
        void haveDryRunsWithTheSuffix() throws IOException {
            String dryRun = archive().storeDryRun(TestData.preparedCancellation(), CONTENT);

            assertThat(dryRun).isEqualTo(invoicesDir.resolve(
                    "2026-12-01 Max Mustermann Beispielkunde Stornorechnung 310 für 2026-10-dry-run.pdf").toString());
        }

        @Test
        void shareTheNumbersWithInvoices() throws IOException {
            String invoice = archive().store(invoice("310", LocalDate.of(2026, 11, 30), YearMonth.of(2026, 11)),
                    CONTENT);

            assertThatThrownBy(() -> archive().store(TestData.preparedCancellation(), CONTENT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("invoice number 310 is already used: " + invoice);
        }

        @Test
        void blockAnInvoiceWithTheSameNumber() throws IOException {
            String cancellation = archive().store(TestData.preparedCancellation(), CONTENT);

            assertThatThrownBy(() -> archive().store(invoice("310", LocalDate.of(2026, 12, 2), YearMonth.of(2026, 11)),
                    CONTENT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("invoice number 310 is already used: " + cancellation);
        }

        @Test
        void areLoadedByTheirNumber() throws IOException {
            archive().store(TestData.prepared(), "invoice".getBytes());
            String stored = archive().store(TestData.preparedCancellation(), CONTENT);

            InvoiceArchive.StoredFile file = archive().load("310");

            assertThat(file.location()).isEqualTo(stored);
            assertThat(file.eInvoice()).isEqualTo(CONTENT);
            assertThat(archive().load("302").eInvoice()).isEqualTo("invoice".getBytes());
        }

        @Test
        void areFoundOnceIfBothTemplatesAreTheSame() throws IOException {
            FileInvoiceArchive same = new FileInvoiceArchive(invoicesDir, "{number}", "{number}");
            String stored = same.store(TestData.preparedCancellation(), CONTENT);

            assertThat(same.load("310").location()).isEqualTo(stored);
        }

        @Test
        void areFoundWithTheInvoicesOfTheSamePeriod() throws IOException {
            String cancellation = archive().store(TestData.preparedCancellation(), CONTENT);

            assertThat(archive().find(TestData.customer(), TestData.invoice().period())).containsExactly(cancellation);
            assertThat(archive().find(TestData.invoice().period())).containsExactly(cancellation);
        }

        @Test
        void areFoundOnceIfBothTemplatesMatchTheSameFile() throws IOException {
            FileInvoiceArchive same = new FileInvoiceArchive(invoicesDir, "{number} {period}", "{number} {period}");
            String stored = same.store(TestData.preparedCancellation(), CONTENT);

            assertThat(same.find(TestData.customer(), TestData.invoice().period())).containsExactly(stored);
        }

        @Test
        void rejectAnInvalidTemplateRightAway() {
            assertThatIllegalArgumentException().isThrownBy(() -> new FileInvoiceArchive(tempDir, null, "Storno.pdf"))
                    .withMessageContaining("cancellation file name template must contain {number}");
        }
    }

    @Test
    void aStoredFileIsImmutableAndComparedByContent() {
        byte[] content = {1, 2, 3};
        InvoiceArchive.StoredFile file = new InvoiceArchive.StoredFile("a.pdf", content);
        content[0] = 9;
        file.eInvoice()[1] = 9;

        assertThat(file.eInvoice()).containsExactly(1, 2, 3);
        assertThat(file).isEqualTo(new InvoiceArchive.StoredFile("a.pdf", new byte[] {1, 2, 3}));
        assertThat(file).hasSameHashCodeAs(new InvoiceArchive.StoredFile("a.pdf", new byte[] {1, 2, 3}));
        assertThat(file.toString()).contains("3 bytes");
    }
}
