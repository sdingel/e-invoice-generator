package de.steffendingel.einvoicegenerator.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.NoSuchFileException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The flow of {@link InvoiceService} with simple stand-ins for counter, codec and archive, so that every failure
 * can be provoked. The real implementations are tested in {@link InvoiceServiceIntegrationTest}.
 */
class InvoiceServiceTest {

    /** Invoice counter in memory. */
    static final class Numbers implements InvoiceNumberSource {
        long next = 302;
        IOException markUsedFailure;

        @Override
        public String peekNext() {
            return String.valueOf(next);
        }

        @Override
        public void markUsed(String number) throws IOException {
            if (markUsedFailure != null) {
                throw markUsedFailure;
            }
            if (!number.equals(peekNext())) {
                throw new IOException("unexpected number " + number);
            }
            next++;
        }
    }

    /**
     * A codec that writes "ZUGFeRD <number>" and reads back what it has written (or what {@link #put} gives it);
     * anything else cannot be read. Writing fails with {@link #findings}, if set; reading content in
     * {@link #crashes} throws that exception (like PDFBox for a damaged PDF).
     */
    static final class Codec implements InvoiceCodec {
        final Map<String, InvoiceWithFormat> contents = new LinkedHashMap<>();
        final Map<String, RuntimeException> crashes = new LinkedHashMap<>();
        final List<InvoiceWithFormat> written = new ArrayList<>();
        String findings;

        void put(String content, Invoice invoice) {
            contents.put(content, new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));
        }

        @Override
        public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
            written.add(invoiceWithFormat);
            if (findings != null) {
                throw new InvoiceValidationException(findings);
            }
            String content = "ZUGFeRD " + invoiceWithFormat.invoice().invoiceNumber();
            contents.put(content, invoiceWithFormat);
            return content.getBytes(StandardCharsets.UTF_8);
        }

        @Override
        public InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException {
            String content = new String(input, StandardCharsets.UTF_8);
            if (crashes.containsKey(content)) {
                throw crashes.get(content);
            }
            InvoiceWithFormat read = contents.get(content);
            if (read == null) {
                throw new InvoiceValidationException("the PDF contains no embedded factur-x.xml");
            }
            return read;
        }
    }

    /** Archive in memory: file name → content; dry runs separately. Finding by period returns all files. */
    static class Archive implements InvoiceArchive {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        final Map<String, byte[]> dryRuns = new LinkedHashMap<>();
        IOException storeFailure;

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
        public String store(PreparedInvoice invoice, byte[] eInvoice) throws IOException {
            if (storeFailure != null) {
                throw storeFailure;
            }
            String name = invoice.invoice().invoiceNumber() + "_" + invoice.customer().id() + ".pdf";
            files.put(name, eInvoice);
            return name;
        }

        @Override
        public String storeDryRun(PreparedInvoice invoice, byte[] eInvoice) {
            String name = invoice.invoice().invoiceNumber() + "_" + invoice.customer().id() + "-dry-run.pdf";
            dryRuns.put(name, eInvoice);
            return name;
        }

        @Override
        public Optional<String> findNumber(String number) {
            return files.keySet().stream().filter(name -> name.startsWith(number + "_")).findFirst();
        }

        @Override
        public StoredFile load(String number) throws IOException {
            List<String> names = files.keySet().stream().filter(name -> name.startsWith(number + "_")).toList();
            if (names.isEmpty()) {
                throw new NoSuchInvoiceException("0 invoices with number " + number);
            }
            if (names.size() > 1) {
                throw new IOException(names.size() + " invoices with number " + number);
            }
            return new StoredFile(names.get(0), files.get(names.get(0)));
        }
    }

    private final Numbers numbers = new Numbers();
    private final Codec codec = new Codec();
    private final Archive archive = new Archive();

    private InvoiceService service() {
        return new InvoiceService(numbers, new InvoiceFactory(TestData.seller()), codec, archive);
    }

    private PreparedInvoice prepared() throws IOException {
        return service().prepare(TestData.request("37.5"), false);
    }

    private PreparedInvoice preparedDryRun() throws IOException {
        return service().prepare(TestData.request("37.5"), true);
    }

    @Test
    void prepareBuildsTheModelWithTheNextNumberWithoutUsingItUp() throws IOException {
        PreparedInvoice prepared = prepared();

        assertThat(prepared.customer()).isEqualTo(TestData.customer());
        assertThat(prepared.invoice()).isEqualTo(TestData.invoice());
        assertThat(numbers.peekNext()).isEqualTo("302");
    }

    @Test
    void generateWritesZugferdStoresItAndUsesUpTheNumber() throws Exception {
        String stored = service().generate(prepared());

        assertThat(codec.written).containsExactly(new InvoiceWithFormat(TestData.invoice(), InvoiceFormat.ZUGFERD));
        assertThat(stored).isEqualTo("302_beispiel.pdf");
        assertThat(new String(archive.files.get(stored), StandardCharsets.UTF_8)).isEqualTo("ZUGFeRD 302");
        assertThat(numbers.peekNext()).isEqualTo("303");
    }

    @Nested
    class DryRun {

        @Test
        void createsTheSameInvoiceAsTheRealRunExceptForThePrefixOfTheNumber() throws Exception {
            PreparedInvoice prepared = preparedDryRun();
            String dryRun = service().generateDryRun(prepared);

            assertThat(prepared.invoice()).isEqualTo(InvoiceBuilder.copyOf(TestData.invoice())
                    .invoiceNumber("ENTWURF-302").paymentReference("Rechnung ENTWURF-302 vom 02.11.2026").build());
            assertThat(dryRun).isEqualTo("ENTWURF-302_beispiel-dry-run.pdf");
            assertThat(new String(archive.dryRuns.get(dryRun), StandardCharsets.UTF_8)).isEqualTo("ZUGFeRD ENTWURF-302");
            assertThat(archive.files).isEmpty();
            assertThat(numbers.peekNext()).isEqualTo("302");

            String stored = service().generate(prepared());

            assertThat(new String(archive.files.get(stored), StandardCharsets.UTF_8)).isEqualTo("ZUGFeRD 302");
        }

        @Test
        void usesTheConfiguredPrefix() throws Exception {
            InvoiceService service = new InvoiceService(numbers, new InvoiceFactory(TestData.seller()), codec, archive,
                    "TEST_");

            assertThat(service.dryRunPrefix()).isEqualTo("TEST_");
            assertThat(service.prepare(TestData.request("37.5"), true).invoice().invoiceNumber()).isEqualTo("TEST_302");
            assertThat(service.prepareCancellation(TestData.invoice(), TestData.customer(), TestData.CANCELLATION_DATE,
                    null, true).invoice().invoiceNumber()).isEqualTo("TEST_302");
        }

        @Test
        void requiresAPrefix() {
            InvoiceFactory factory = new InvoiceFactory(TestData.seller());

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new InvoiceService(numbers, factory, codec, archive, " "))
                    .withMessage("dryRunPrefix must not be blank");
        }

        @Test
        void refusesAnInvoiceThatWasNotPreparedAsADryRun() throws Exception {
            PreparedInvoice prepared = prepared();

            assertThatIllegalArgumentException().isThrownBy(() -> service().generateDryRun(prepared))
                    .withMessage("invoice 302 was not prepared as a dry run (no prefix \"ENTWURF-\")");
            assertThat(archive.dryRuns).isEmpty();
        }

        @Test
        void aRealRunRefusesAnInvoicePreparedAsADryRun() throws Exception {
            PreparedInvoice prepared = preparedDryRun();

            assertThatThrownBy(() -> service().generate(prepared))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("ENTWURF-302 is no longer the next number (now 302)");
            assertThat(archive.files).isEmpty();
        }

        @Test
        void storesNothingIfTheCodecFindsAProblem() throws Exception {
            codec.findings = "error: [BR-CO-15] ...";
            PreparedInvoice prepared = preparedDryRun();

            assertThatThrownBy(() -> service().generateDryRun(prepared))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("error: [BR-CO-15] ...");
            assertThat(archive.dryRuns).isEmpty();
        }

        @Test
        void refusesANumberThatIsNoLongerTheNextOne() throws Exception {
            PreparedInvoice prepared = preparedDryRun();
            numbers.next = 303;

            assertThatThrownBy(() -> service().generateDryRun(prepared))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("302 is no longer the next number (now 303)");
            assertThat(codec.written).isEmpty();
            assertThat(archive.dryRuns).isEmpty();
        }

        /** Like a real run when storing; e.g. the counter file was reset. Dry runs do not count. */
        @Test
        void refusesANumberThatIsAlreadyUsed() throws Exception {
            archive.dryRuns.put("ENTWURF-302_beispiel-dry-run.pdf", new byte[] {1});
            String dryRun = service().generateDryRun(preparedDryRun());
            archive.files.put("302_muster.pdf", new byte[] {1});

            assertThatThrownBy(() -> service().generateDryRun(preparedDryRun()))
                    .isInstanceOf(IOException.class)
                    .hasMessage("invoice number 302 is already used: 302_muster.pdf. Is the invoice counter file"
                            + " correct?");
            assertThat(archive.dryRuns).containsOnlyKeys(dryRun);
        }
    }

    @Nested
    class WhenSomethingFails {

        @Test
        void findingsOfTheCodecStoreNothingAndKeepTheNumber() throws IOException {
            codec.findings = "missing text in the PDF: \"302\"\nnot PDF/A-3b: rule 6.2.11.4.1-1: ...";
            PreparedInvoice prepared = prepared();

            assertThatThrownBy(() -> service().generate(prepared))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage(codec.findings);
            assertThat(archive.files).isEmpty();
            assertThat(numbers.peekNext()).isEqualTo("302");
        }

        @Test
        void refusesANumberThatIsNoLongerTheNextOne() throws Exception {
            PreparedInvoice prepared = prepared();
            numbers.next = 303; // another invoice was created in the meantime

            assertThatThrownBy(() -> service().generate(prepared))
                    .isInstanceOf(IOException.class)
                    .hasMessage("invoice number 302 is no longer the next number (now 303); please start again");
            assertThat(codec.written).isEmpty();
            assertThat(archive.files).isEmpty();
        }

        @Test
        void anErrorWhenStoringKeepsTheNumber() throws Exception {
            archive.storeFailure = new IOException("disk full");
            PreparedInvoice prepared = prepared();

            assertThatThrownBy(() -> service().generate(prepared)).isInstanceOf(IOException.class)
                    .hasMessage("disk full");
            assertThat(numbers.peekNext()).isEqualTo("302");
        }

        @Test
        void anErrorOfTheCounterSaysThatTheInvoiceWasStored() throws Exception {
            numbers.markUsedFailure = new IOException("counter file is read-only");
            PreparedInvoice prepared = prepared();

            assertThatThrownBy(() -> service().generate(prepared)).isInstanceOf(IOException.class)
                    .hasMessage("the invoice was stored as 302_beispiel.pdf, but the invoice counter could not be"
                            + " updated: counter file is read-only. Set it to the next number by hand.");
            assertThat(archive.files).containsOnlyKeys("302_beispiel.pdf");
        }
    }

    /** Reading stored files back: the codec reads what it has been given with {@link Codec#put}. */
    @Nested
    class StoredFiles {

        private final BillingPeriod period = TestData.invoice().period();
        /** The example invoice 302, cancelled by 310. */
        private static final CancelledInvoice CANCELLED_302 = new CancelledInvoice(
                new PrecedingInvoice("302", LocalDate.of(2026, 11, 2)),
                new PrecedingInvoice("310", TestData.CANCELLATION_DATE));

        private void store(String name, Invoice invoice) {
            codec.put(name, invoice);
            archive.files.put(name, name.getBytes(StandardCharsets.UTF_8));
        }

        @Test
        void findExistingFindsNothingWithoutFiles() throws IOException {
            assertThat(service().findExisting(TestData.customer(), period))
                    .isEqualTo(new InvoiceService.ExistingInvoices(List.of(), List.of(), List.of(), List.of()));
        }

        /** The example invoice with this number for a buyer with this name and customer number. */
        private Invoice invoiceFor(String number, String name, String customerNumber) {
            Invoice invoice = TestData.invoice(number);
            Buyer buyer = invoice.buyer();
            return InvoiceBuilder.copyOf(invoice).buyer(new Buyer(name, buyer.address(), customerNumber,
                    buyer.email(), buyer.contact())).build();
        }

        @Test
        void findExistingReportsAnInvoiceThatIsNotCancelled() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("303_muster.pdf", invoiceFor("303", "Muster AG", "10027"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("302_beispiel.pdf"), List.of(), List.of(), List.of()));
        }

        @Test
        void findExistingFindsTheCustomerByTheCustomerNumberOnly() throws IOException {
            store("302_renamed.pdf", invoiceFor("302", "Alter Name GmbH", "K-4711"));
            store("304_untrimmed.pdf", invoiceFor("304", TestData.customer().name(), " K-4711 "));
            store("303_same-name.pdf", invoiceFor("303", TestData.customer().name(), "K-0815"));

            assertThat(service().findExisting(TestData.customer(), period).notCancelled())
                    .containsExactly("302_renamed.pdf");
        }

        @Test
        void findExistingReportsUnreadableFilesOfAllCustomers() throws IOException {
            archive.files.put("301_muster.pdf", "not an e-invoice".getBytes(StandardCharsets.UTF_8));

            assertThat(service().findExisting(TestData.customer(), period).unreadable())
                    .extracting(InvoiceService.UnreadableFile::location).containsExactly("301_muster.pdf");
        }

        @Test
        void findExistingSortsOutCancelledInvoices() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_beispiel.pdf", TestData.cancellation("310", "302"));
            store("311_beispiel.pdf", TestData.invoice("311"));
            store("312_beispiel.pdf", TestData.invoice("312"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("311_beispiel.pdf", "312_beispiel.pdf"),
                            List.of(CANCELLED_302), List.of(), List.of()));
        }

        @Test
        void findExistingSortsOutReplacedInvoices() throws IOException {
            store("301_beispiel.pdf", TestData.invoice("301"));
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("309_beispiel.pdf", TestData.cancellation("309", "301"));
            store("310_beispiel.pdf", TestData.cancellation("310", "302"));
            store("311_beispiel.pdf", TestData.replacement("311", "302"));
            // an invoice of another customer that refers to 301 does not replace it
            store("312_muster.pdf", InvoiceBuilder.copyOf(invoiceFor("312", "Muster AG", "10027"))
                    .precedingInvoice(new PrecedingInvoice("301", TestData.invoice().invoiceDate()))
                    .note("Diese Rechnung ersetzt Rechnung 301.").build());

            CancelledInvoice cancelled301 = new CancelledInvoice(
                    new PrecedingInvoice("301", TestData.invoice().invoiceDate()),
                    new PrecedingInvoice("309", TestData.CANCELLATION_DATE));
            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("311_beispiel.pdf"), List.of(cancelled301),
                            List.of(new InvoiceService.ReplacedInvoice(CANCELLED_302, "311")), List.of()));
        }

        @Test
        void aCancelledReplacementCanBeReplacedInTurn() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_beispiel.pdf", TestData.cancellation("310", "302"));
            store("311_beispiel.pdf", TestData.replacement("311", "302"));
            store("312_beispiel.pdf", TestData.cancellation("312", "311"));

            InvoiceService.ExistingInvoices existing = service().findExisting(TestData.customer(), period);

            assertThat(existing.notCancelled()).isEmpty();
            assertThat(existing.replaced()).containsExactly(new InvoiceService.ReplacedInvoice(CANCELLED_302, "311"));
            assertThat(existing.cancelled()).containsExactly(new CancelledInvoice(
                    new PrecedingInvoice("311", TestData.invoice().invoiceDate()),
                    new PrecedingInvoice("312", TestData.CANCELLATION_DATE)));
        }

        @Test
        void findExistingIgnoresCancellationsOfOtherInvoices() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_beispiel.pdf", TestData.cancellation("310", "299"));

            assertThat(service().findExisting(TestData.customer(), period).notCancelled())
                    .containsExactly("302_beispiel.pdf");
        }

        @Test
        void findExistingReportsFilesThatCannotBeRead() throws IOException {
            archive.files.put("301_beispiel.pdf", "not an e-invoice".getBytes(StandardCharsets.UTF_8));
            store("302_beispiel.pdf", TestData.invoice("302"));

            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of("302_beispiel.pdf"), List.of(), List.of(),
                            List.of(new InvoiceService.UnreadableFile("301_beispiel.pdf",
                                    "the PDF contains no embedded factur-x.xml"))));
        }

        @Test
        void aFileInAnotherFormatIsUnreadable() throws IOException {
            codec.contents.put("301_beispiel.xml", new InvoiceWithFormat(TestData.invoice("301"), InvoiceFormat.CII));
            archive.files.put("301_beispiel.xml", "301_beispiel.xml".getBytes(StandardCharsets.UTF_8));

            assertThat(service().findExisting(TestData.customer(), period).unreadable()).containsExactly(
                    new InvoiceService.UnreadableFile("301_beispiel.xml", "not a ZUGFeRD invoice but CII"));
        }

        @Test
        void findCancellationFindsItAlsoForAnotherCustomer() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_umbenannt.pdf", TestData.cancellation("310", "302"));

            InvoiceService.CancellationSearch search = service().findCancellation(TestData.invoice("302"));

            assertThat(search.cancellation()).contains(
                    new InvoiceService.StoredFileContent("310_umbenannt.pdf", TestData.cancellation("310", "302")));
            assertThat(search.unreadable()).isEmpty();
        }

        @Test
        void findCancellationFindsNothingForAnInvoiceThatIsNotCancelled() throws IOException {
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_beispiel.pdf", TestData.cancellation("310", "299"));
            archive.files.put("311_beispiel.pdf", "broken".getBytes(StandardCharsets.UTF_8));

            InvoiceService.CancellationSearch search = service().findCancellation(TestData.invoice("302"));

            assertThat(search.cancellation()).isEmpty();
            assertThat(search.unreadable()).containsExactly(
                    new InvoiceService.UnreadableFile("311_beispiel.pdf", "the PDF contains no embedded factur-x.xml"));
        }

        /** One foreign file must never block the tool, even if the codec fails unexpectedly on it. */
        @Test
        void aFileOnWhichTheCodecFailsUnexpectedlyIsUnreadable() throws IOException {
            codec.crashes.put("damaged", new IllegalStateException("broken cross-reference table"));
            archive.files.put("301_beispiel.pdf", "damaged".getBytes(StandardCharsets.UTF_8));
            store("302_beispiel.pdf", TestData.invoice("302"));
            store("310_beispiel.pdf", TestData.cancellation("310", "302"));

            InvoiceService.UnreadableFile unreadable = new InvoiceService.UnreadableFile("301_beispiel.pdf",
                    "unexpected error: IllegalStateException: broken cross-reference table");
            assertThat(service().findExisting(TestData.customer(), period)).isEqualTo(
                    new InvoiceService.ExistingInvoices(List.of(),
                            List.of(CANCELLED_302), List.of(), List.of(unreadable)));
            InvoiceService.CancellationSearch search = service().findCancellation(TestData.invoice("302"));
            assertThat(search.cancellation()).isPresent();
            assertThat(search.unreadable()).containsExactly(unreadable);
        }

        @Test
        void aFileThatDisappearsIsReportedAsUnreadable() throws IOException {
            InvoiceArchive vanishing = new Archive() {
                @Override
                public List<String> find(BillingPeriod period) {
                    return List.of("weg.pdf");
                }
            };
            InvoiceService service = new InvoiceService(numbers, new InvoiceFactory(TestData.seller()), codec,
                    vanishing);

            assertThat(service.findCancellation(TestData.invoice()).unreadable())
                    .containsExactly(new InvoiceService.UnreadableFile("weg.pdf", "weg.pdf"));
        }
    }

    @Nested
    class Cancellation {

        private PreparedInvoice preparedCancellation() throws IOException {
            return preparedCancellation(false);
        }

        private PreparedInvoice preparedCancellation(boolean dryRun) throws IOException {
            numbers.next = 310;
            return service().prepareCancellation(TestData.invoice(), TestData.customer(),
                    TestData.CANCELLATION_DATE, "Falscher Stundensatz", dryRun);
        }

        @Test
        void prepareTakesTheNextNumberWithoutUsingItUp() throws IOException {
            PreparedInvoice cancellation = preparedCancellation();

            assertThat(cancellation.customer()).isEqualTo(TestData.customer());
            assertThat(cancellation.invoice()).isEqualTo(TestData.cancellation("Falscher Stundensatz"));
            assertThat(numbers.peekNext()).isEqualTo("310");
        }

        @Test
        void prepareRejectsTheCancellationOfACancellation() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> service().prepareCancellation(TestData.cancellation(), TestData.customer(),
                            TestData.CANCELLATION_DATE, null, false))
                    .withMessageContaining("is itself a cancellation");
        }

        @Test
        void generateWritesStoresAndUsesUpTheNumberLikeAnInvoice() throws Exception {
            String stored = service().generate(preparedCancellation());

            assertThat(new String(archive.files.get(stored), StandardCharsets.UTF_8)).isEqualTo("ZUGFeRD 310");
            assertThat(numbers.peekNext()).isEqualTo("311");
        }

        @Test
        void dryRunHasThePrefixAndKeepsTheNumber() throws Exception {
            PreparedInvoice cancellation = preparedCancellation(true);
            service().generateDryRun(cancellation);

            assertThat(cancellation.invoice()).isEqualTo(InvoiceBuilder.copyOf(TestData.cancellation(
                    "Falscher Stundensatz")).invoiceNumber("ENTWURF-310").build());
            assertThat(archive.dryRuns).containsOnlyKeys("ENTWURF-310_beispiel-dry-run.pdf");
            assertThat(numbers.peekNext()).isEqualTo("310");
        }
    }

    @Nested
    class FindPrevious {

        @Test
        void loadsTheInvoiceWithTheNumberBeforeTheNextOne() throws Exception {
            service().generate(prepared());

            assertThat(service().findPrevious()).hasValueSatisfying(previous -> {
                assertThat(previous.number()).isEqualTo("302");
                assertThat(previous.invoice()).contains(TestData.invoice());
                assertThat(previous.unreadable()).isEmpty();
            });
        }

        @Test
        void loadsACancellationToo() throws Exception {
            numbers.next = 310;
            service().generate(TestData.preparedCancellation());

            assertThat(service().findPrevious()).hasValueSatisfying(previous ->
                    assertThat(previous.invoice()).contains(TestData.cancellation()));
        }

        @Test
        void findsNothingWithoutSuchAFile() throws Exception {
            assertThat(service().findPrevious()).isEmpty();
        }

        @Test
        void findsNothingBeforeTheFirstNumber() throws Exception {
            numbers.next = 1;
            archive.files.put("0_beispiel.pdf", "broken".getBytes(StandardCharsets.UTF_8));

            assertThat(service().findPrevious()).isEmpty();
        }

        @Test
        void reportsAFileThatCannotBeRead() throws Exception {
            archive.files.put("301_beispiel.pdf", "broken".getBytes(StandardCharsets.UTF_8));

            assertThat(service().findPrevious()).hasValueSatisfying(previous -> {
                assertThat(previous.number()).isEqualTo("301");
                assertThat(previous.invoice()).isEmpty();
                assertThat(previous.unreadable())
                        .contains("cannot read 301_beispiel.pdf: the PDF contains no embedded factur-x.xml");
            });
        }

        @Test
        void reportsTwoFilesWithTheNumberAsUnreadable() throws Exception {
            archive.files.put("301_beispiel.pdf", "a".getBytes(StandardCharsets.UTF_8));
            archive.files.put("301_muster.pdf", "b".getBytes(StandardCharsets.UTF_8));

            assertThat(service().findPrevious()).hasValueSatisfying(previous ->
                    assertThat(previous.unreadable()).contains("2 invoices with number 301"));
        }
    }

    @Nested
    class LoadInvoice {

        @Test
        void readsTheStoredInvoiceWithThisNumber() throws Exception {
            service().generate(prepared());

            assertThat(service().loadInvoice("302")).isEqualTo(TestData.invoice());
        }

        @Test
        void reportsAnArchiveError() {
            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(IOException.class)
                    .hasMessage("0 invoices with number 302");
        }

        @Test
        void namesTheFileThatCannotBeRead() {
            archive.files.put("302_beispiel.pdf", "broken".getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("cannot read 302_beispiel.pdf: the PDF contains no embedded factur-x.xml");
        }

        @Test
        void reportsAnUnexpectedErrorWhileReadingAsUnreadable() {
            codec.crashes.put("damaged", new IllegalStateException("broken cross-reference table"));
            archive.files.put("302_beispiel.pdf", "damaged".getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("cannot read 302_beispiel.pdf: unexpected error: IllegalStateException: broken"
                            + " cross-reference table");
        }

        @Test
        void requiresAZugferdInvoice() {
            codec.contents.put("cii", new InvoiceWithFormat(TestData.invoice(), InvoiceFormat.CII));
            archive.files.put("302_beispiel.xml", "cii".getBytes(StandardCharsets.UTF_8));

            assertThatThrownBy(() -> service().loadInvoice("302"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("cannot read 302_beispiel.xml: not a ZUGFeRD invoice but CII");
        }

        @Test
        void refusesAFileWhoseInvoiceHasAnotherNumber() throws Exception {
            service().generate(prepared());
            archive.files.put("303_beispiel.pdf", archive.files.remove("302_beispiel.pdf"));

            assertThatThrownBy(() -> service().loadInvoice("303"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("303_beispiel.pdf contains invoice number 302, not 303");
        }
    }
}
