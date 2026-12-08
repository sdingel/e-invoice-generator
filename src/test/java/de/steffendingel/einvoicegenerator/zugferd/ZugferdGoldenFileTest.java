package de.steffendingel.einvoicegenerator.zugferd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.Totals;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Golden files: ZUGFeRD invoices as the layer has written them, in {@code src/test/resources/golden/zugferd/}, one
 * series per kind of invoice ({@code invoice-01.pdf}, {@code invoice-02.pdf}, ...; the highest number is the newest).
 *
 * <ul>
 *   <li><b>Guard:</b> the XML embedded in the ZUGFeRD invoice of a fixed model must be exactly the XML embedded in
 *       the newest golden file of its kind. The PDFs themselves are not compared: every new PDF has another creation
 *       date and document ID. If the XML changes, the test fails and writes the new PDF as a candidate; if the change
 *       is intended, the candidate is added as the next golden file. A golden file is never changed or deleted, so
 *       that every invoice the tool has ever written stays in the tests.</li>
 *   <li><b>Reading:</b> every golden file reads back to the fixed model of its kind (backward compatibility).</li>
 * </ul>
 *
 * <p>The models are fixed code here, not {@link de.steffendingel.einvoicegenerator.api.TestData}, so that a change
 * of the test data cannot change what a golden file is expected to contain. The attachment of the invoice is the
 * checked-in timesheet, because its content is part of the XML.
 */
class ZugferdGoldenFileTest {

    static final Path DIRECTORY = Path.of("src/test/resources/golden/zugferd");
    private static final Path CANDIDATES = Path.of("target/golden-candidates/zugferd");
    private static final Pattern FILE_NAME = Pattern.compile("([a-z]+)-([0-9]{2})\\.pdf");

    private static final XmlExtractor EXTRACTOR = new XmlExtractor();

    /** The kinds of invoices, each with its own series of golden files and its fixed model. */
    enum Kind {
        INVOICE("invoice") {
            @Override
            Invoice model() throws IOException {
                return invoice(PAYMENT_REFERENCE, PdfTestSupport.timesheet());
            }

            @Override
            Invoice model(int goldenFile) throws IOException {
                // the payment reference (BT-83) was added in #107, with invoice-02; the total line of the timesheet
                // in #127, with invoice-03
                if (goldenFile < 3) {
                    return invoice(goldenFile < 2 ? null : PAYMENT_REFERENCE, PdfTestSupport.timesheetWithoutTotal());
                }
                return model();
            }
        },
        CANCELLATION("cancellation") {
            @Override
            Invoice model() {
                return cancellation();
            }
        },
        REPLACEMENT("replacement") {
            @Override
            Invoice model() throws IOException {
                return replacement(PdfTestSupport.timesheet());
            }

            @Override
            Invoice model(int goldenFile) throws IOException {
                // the total line of the timesheet was added in #127, with replacement-02
                return goldenFile < 2 ? replacement(PdfTestSupport.timesheetWithoutTotal()) : model();
            }
        };

        final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }

        /** The model that is written now, the model of the newest golden file. */
        abstract Invoice model() throws IOException;

        /** The model that the golden file with this number reads back to. */
        @SuppressWarnings("unused") // goldenFile is used by the constants that override this method
        Invoice model(int goldenFile) throws IOException {
            return model();
        }

        static Kind of(Path goldenFile) {
            Matcher matcher = FILE_NAME.matcher(goldenFile.getFileName().toString());
            assertThat(matcher.matches()).as("file name of %s", goldenFile).isTrue();
            return Stream.of(values()).filter(kind -> kind.prefix.equals(matcher.group(1))).findFirst()
                    .orElseThrow(() -> new AssertionError("no kind of invoice for " + goldenFile));
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void theEmbeddedXmlIsTheOneOfTheNewestGoldenFile(Kind kind) throws Exception {
        byte[] pdf = PdfTestSupport.write(kind.model());
        byte[] xml = EXTRACTOR.extract(pdf);

        Optional<Path> newest = goldenFiles().filter(file -> Kind.of(file) == kind)
                .max(Comparator.comparing(Path::getFileName));
        if (newest.isPresent() && new String(EXTRACTOR.extract(Files.readAllBytes(newest.get())),
                StandardCharsets.UTF_8).equals(new String(xml, StandardCharsets.UTF_8))) {
            return;
        }
        int next = newest.map(file -> number(file) + 1).orElse(1);
        String fileName = String.format(Locale.ROOT, "%s-%02d.pdf", kind.prefix, next);
        Files.createDirectories(CANDIDATES);
        Path candidate = Files.write(CANDIDATES.resolve(fileName), pdf);
        fail("The XML embedded in the %s differs from the one in the newest golden file %s. A golden file is never"
                        + " changed: if the change is intended, add the output as the next golden file (and check that"
                        + " %s still passes): cp %s %s",
                kind.prefix, newest.map(Path::toString).orElse("(none)"), getClass().getSimpleName(), candidate,
                DIRECTORY.resolve(fileName));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldenFiles")
    void everyGoldenFileReadsBackToItsModel(Path goldenFile) throws Exception {
        InvoiceWithFormat read = PdfTestSupport.codec().readInvoice(Files.readAllBytes(goldenFile));

        assertThat(read.format()).isEqualTo(InvoiceFormat.ZUGFERD);
        assertThat(read.invoice()).isEqualTo(Kind.of(goldenFile).model(number(goldenFile)));
    }

    static Stream<Path> goldenFiles() throws IOException {
        if (!Files.isDirectory(DIRECTORY)) {
            return Stream.empty();
        }
        try (Stream<Path> files = Files.list(DIRECTORY)) {
            return files.sorted().toList().stream();
        }
    }

    private static int number(Path goldenFile) {
        Matcher matcher = FILE_NAME.matcher(goldenFile.getFileName().toString());
        assertThat(matcher.matches()).isTrue();
        return Integer.parseInt(matcher.group(2));
    }

    /**
     * An invoice with every optional value (the payment reference only in newer golden files): all references, VAT ID and tax number, contact and e-mail of the buyer
     * and the timesheet (the content of the checked-in example timesheet, which changed in #127). Only one attachment: with several, the EN 16931 rules give two false warnings, and the layer
     * rejects the invoice.
     */
    static Invoice invoice(String paymentReference, byte[] timesheet) {
        LineItem item = item(new BigDecimal("37.5"));
        return new Invoice(InvoiceType.INVOICE, "1001", LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 2),
                period(), seller(), buyer(), references(), item, "EUR", Totals.calculate(item),
                "Zahlbar bis 02.12.2026 ohne Abzug.", paymentReference, null, null, List.of(
                        new Attachment("stundennachweis-2026-10.pdf", "Tätigkeitsnachweis 10/2026", timesheet)));
    }

    /** The cancellation of {@link #invoice(String, byte[])}, with a reason. */
    static Invoice cancellation() {
        LineItem item = item(new BigDecimal("-37.5"));
        return new Invoice(InvoiceType.CANCELLATION, "1002", LocalDate.of(2026, 12, 1), null, period(),
                seller().withoutBankDetails(), buyer(), references(), item, "EUR", Totals.calculate(item),
                "Wird mit der korrigierten Rechnung verrechnet.", null,
                new PrecedingInvoice("1001", LocalDate.of(2026, 11, 2)), "Falscher Stundensatz", List.of());
    }

    /**
     * The invoice that replaces {@link #invoice(String, byte[])} after its {@link #cancellation()}: it refers to the
     * cancelled invoice (BG-3) and has the text about it and the cancellation (BT-22).
     */
    static Invoice replacement(byte[] timesheet) {
        LineItem item = item(new BigDecimal("40"));
        return new Invoice(InvoiceType.INVOICE, "1003", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31),
                period(), seller(), buyer(), references(), item, "EUR", Totals.calculate(item),
                "Zahlbar bis 31.12.2026 ohne Abzug.", "Rechnung 1003 vom 01.12.2026",
                new PrecedingInvoice("1001", LocalDate.of(2026, 11, 2)),
                "Diese Rechnung ersetzt Rechnung 1001 vom 02.11.2026, die mit Stornorechnung 1002 vom 01.12.2026"
                        + " storniert wurde.", List.of(
                        new Attachment("stundennachweis-2026-10.pdf", "Tätigkeitsnachweis 10/2026", timesheet)));
    }

    private static final String PAYMENT_REFERENCE = "Rechnung 1001 vom 02.11.2026";

    private static BillingPeriod period() {
        return new BillingPeriod(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));
    }

    private static LineItem item(BigDecimal quantity) {
        return new LineItem("Beratungs- und Entwicklungsleistungen", quantity, Unit.HOUR, new BigDecimal("95.00"),
                new BigDecimal("19"));
    }

    private static Seller seller() {
        return new Seller("Max Mustermann", new Address("Musterstraße 1", "12345", "Musterstadt", "DE"),
                "DE123456789", "123/456/78901", "DE89370400440532013000", "COBADEFFXXX", "max@example.com",
                "+49 000 0000000");
    }

    private static Buyer buyer() {
        return new Buyer("Müller & Söhne GmbH", new Address("Beispielweg 2", "01067", "Beispielstadt", "DE"),
                "K-4711", "buchhaltung@example.com", "Erika Musterfrau");
    }

    private static References references() {
        return new References("Vertrag vom 15.01.2026", "4500012345", "ABC-123", "70001234");
    }
}
