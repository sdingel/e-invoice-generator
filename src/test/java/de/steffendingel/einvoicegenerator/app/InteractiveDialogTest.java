package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.business.CancellationNote;
import de.steffendingel.einvoicegenerator.business.ConfiguredReferences;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PaymentNote;
import de.steffendingel.einvoicegenerator.business.PaymentReference;
import de.steffendingel.einvoicegenerator.business.PreparedInvoice;
import de.steffendingel.einvoicegenerator.business.ReplacementNote;
import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.business.TimesheetLabel;
import de.steffendingel.einvoicegenerator.business.TimesheetSelection;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.zugferd.PdfTextExtractor;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The dialog with prepared answers and simple stand-ins for the steps. */
class InteractiveDialogTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 13);

    @TempDir
    Path workDir;

    @TempDir
    Path homeDir;

    private final StubArchive archive = new StubArchive();
    private final List<PreparedInvoice> generated = archive.stored;
    private final List<PreparedInvoice> dryRuns = archive.dryRuns;
    private boolean dryRun;
    private long nextNumber = 304;
    /**
     * Another invoice takes the next number right after this call of {@code peekNext} (1 for the first), 0 for
     * never.
     */
    private int anotherInvoiceAfterPeek;
    private DisplayFormat format = DisplayFormat.defaults();
    private TimesheetLabel timesheetLabel = new TimesheetLabel(null);
    private PaymentReference paymentReference = new PaymentReference(null);
    private ReplacementNote replacementNote = new ReplacementNote(null);
    /** {@code timesheetDir} of {@code settings.yaml}. */
    private Path timesheetDir;
    /** The timesheet selection of the first customer. */
    private TimesheetSelection timesheet = TimesheetSelection.NONE;
    private PdfTextExtractor textExtractor = pdf -> "";

    @BeforeEach
    void createTimesheet() throws IOException {
        Files.writeString(workDir.resolve("nachweis.pdf"), "%PDF-1.7 timesheet");
    }

    private InvoiceService service() {
        InvoiceNumberSource numbers = new InvoiceNumberSource() {
            @Override
            public String peekNext() {
                String next = String.valueOf(nextNumber);
                if (anotherInvoiceAfterPeek > 0 && --anotherInvoiceAfterPeek == 0) {
                    nextNumber++;
                }
                return next;
            }

            @Override
            public void markUsed(String number) {
                nextNumber++;
            }
        };
        return new InvoiceService(numbers, new InvoiceFactory(TestData.seller(), format, new PaymentNote(null),
                paymentReference, new CancellationNote(null), replacementNote, timesheetLabel,
                InvoiceFactory.DEFAULT_VAT_RATE, InvoiceFactory.DEFAULT_CURRENCY), archive.codec(), archive);
    }

    /** The first customer has no references, so that no references are asked. */
    private Outcome run(ScriptedConsole console) {
        return run(console, ConfiguredReferences.NONE);
    }

    /** With the given configured references of the first customer. */
    private Outcome run(ScriptedConsole console, ConfiguredReferences references) {
        Customer second = new Customer("muster", "Muster AG", null, TestData.customer().address(), "10027", null, null,
                new BigDecimal("110"), 14, "Softwareentwicklung", null, null);
        Customer first = TestData.customerWithReferences(references).withTimesheet(timesheet);
        return new InteractiveDialog(service(), List.of(first, second), console, TODAY, workDir, homeDir, timesheetDir,
                textExtractor, format, dryRun).run();
    }

    /** The cancellation of the example invoice with number {@code cancelledNumber}, with this number and date. */
    private static Invoice cancellation(String number, String cancelledNumber, LocalDate date) {
        return InvoiceBuilder.copyOf(TestData.cancellation(number, cancelledNumber)).invoiceDate(date).build();
    }

    /** The only attachment of the only invoice that was created (not as a dry run). */
    private Attachment attachment() {
        assertThat(generated).hasSize(1);
        assertThat(generated.get(0).invoice().attachments()).hasSize(1);
        return generated.get(0).invoice().attachments().get(0);
    }

    @Test
    void labelsTheTimesheetAsConfigured() {
        timesheetLabel = new TimesheetLabel("Stundenzettel {period}");
        ScriptedConsole console = new ScriptedConsole("", "", "9/2026", "y", "nachweis.pdf", "37,5", "");

        Outcome outcome = run(console);

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(attachment()).extracting(Attachment::description).isEqualTo("Stundenzettel 09/2026");
        assertThat(console.transcript()).contains("Attachment               Stundenzettel 09/2026 (nachweis.pdf)");
    }

    @Test
    void createsAnInvoiceWithTheDefaults() {
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

        Outcome outcome = run(console);

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(prepared -> {
            assertThat(prepared.customer().id()).isEqualTo("beispiel");
            assertThat(prepared.invoice().invoiceDate()).isEqualTo(TODAY);
            assertThat(prepared.invoice().period()).isEqualTo(InvoiceFactory.defaultPeriod(TODAY));
            assertThat(prepared.invoice().item().quantity()).isEqualByComparingTo("37.5");
            assertThat(prepared.invoice().invoiceNumber()).isEqualTo("304");
        });
        assertThat(archive.written).containsExactly(generated.get(0).invoice());
        assertThat(attachment()).satisfies(timesheet -> {
            assertThat(timesheet.description()).isEqualTo("Tätigkeitsbericht 10/2026");
            assertThat(timesheet.fileName()).isEqualTo("nachweis.pdf");
            assertThat(timesheet.content()).asString().isEqualTo("%PDF-1.7 timesheet");
        });
        assertThat(console.transcript())
                .contains("Invoice date [13.11.2026]: ")
                .contains("Billing period [10/2026]: ")
                .contains("Invoice no. 304 to Beispiel GmbH")
                .contains("37,50 h × 95,00 €")
                .contains("4.239,38 €")
                .contains("plus 19 % VAT")
                .contains("Due date                 13.12.2026")
                .contains("Payment note             Ich bitte um Überweisung des Betrags bis zum 13.12.2026"
                        + " auf das angegebene Konto.\n"
                        + "Payment reference        Rechnung 304 vom 13.11.2026\n")
                .contains("Creating the invoice …\n\nInvoice created: /invoices/Rechnung 304.pdf")
                .doesNotContainIgnoringCase("dry run");
        assertThat(console.allAnswersUsed()).isTrue();
    }

    @Test
    void reportsAPaymentReferenceThatIsTooLongWithoutStackTrace() {
        paymentReference = new PaymentReference("Rechnung {invoiceNumber} " + "x".repeat(140));
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5");

        assertThat(run(console)).isEqualTo(Outcome.FAILED);
        assertThat(console.transcript()).endsWith("✘ The invoice cannot be created:\n"
                + "  - paymentReference must be at most 140 characters (SEPA remittance information), but has 153: "
                + "Rechnung 304 " + "x".repeat(140) + "\n"
                + "No invoice was stored; the invoice number is still free.");
        assertThat(generated).isEmpty();
        assertThat(console.allAnswersUsed()).isTrue();
    }

    @Nested
    class DryRun {

        @BeforeEach
        void enableDryRun() {
            dryRun = true;
        }

        @Test
        void createsADryRunWithoutUsingUpTheNumber() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(generated).isEmpty();
            assertThat(dryRuns).singleElement().extracting(prepared -> prepared.invoice().invoiceNumber())
                    .isEqualTo("ENTWURF-304");
            assertThat(nextNumber).isEqualTo(304);
            assertThat(console.transcript())
                    .startsWith("Dry run: the invoice number gets the prefix \"ENTWURF-\", the invoice is stored with"
                            + " the suffix -dry-run, the invoice counter is not changed.")
                    .contains("Invoice no. ENTWURF-304 to Beispiel GmbH")
                    .contains("Payment reference        Rechnung ENTWURF-304 vom 13.11.2026")
                    .contains("Create the invoice (dry run)? [Y/n]: ")
                    .contains("Creating the invoice …")
                    .contains("Dry run created: /invoices/Rechnung ENTWURF-304-dry-run.pdf")
                    .contains("The invoice counter was not changed; the next invoice or cancellation gets number 304 again.")
                    .doesNotContain("Invoice created");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        /** A dry run shows what a real run would do now, e.g. after the real invoice to test a template change. */
        @Test
        void warnsAboutAnExistingInvoiceLikeARealRun() {
            archive.put("/invoices/old.pdf", TestData.invoice("302"));
            archive.putUnreadable("/invoices/kaputt.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "", "y", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("⚠ There is already an invoice for Beispielkunde for 10/2026:\n  /invoices/old.pdf\n")
                    .contains("⚠ Cannot read /invoices/kaputt.pdf")
                    .contains("Continue anyway? [y/N]: y");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void asksWhetherTheInvoiceReplacesACancelledInvoiceLikeARealRun() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.invoice("302"));
            archive.put("/invoices/Stornorechnung 310.pdf", cancellation("310", "302", LocalDate.of(2026, 11, 10)));
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(dryRuns).singleElement().extracting(prepared -> prepared.invoice().precedingInvoice())
                    .isEqualTo(new PrecedingInvoice("302", LocalDate.of(2026, 11, 2)));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void storesNothingIfACheckFails() {
            archive.findings = "BR-CO-15";

            assertThat(run(new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", ""))).isEqualTo(Outcome.FAILED);
            assertThat(dryRuns).isEmpty();
            assertThat(nextNumber).isEqualTo(304);
        }
    }

    @Test
    void readsAndShowsEverythingInTheConfiguredFormats() {
        format = new DisplayFormat("MM/dd/yyyy", null, "yyyy-MM", "€#,##0.00", "#,##0.0#", "0 %", ".", ",");
        ScriptedConsole console = new ScriptedConsole("", "1/2/2027", "y", "2026-11", "y", "nachweis.pdf", "37,5", "37.25", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().extracting(PreparedInvoice::invoice).satisfies(invoice -> {
            assertThat(invoice.invoiceDate()).isEqualTo(LocalDate.of(2027, 1, 2));
            assertThat(invoice.period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(invoice.item().quantity()).isEqualByComparingTo("37.25");
        });
        assertThat(console.transcript())
                .contains("Invoice date [11/13/2026]: ")
                .contains("Billing period [2026-12]: ")
                .contains("Please enter a positive number with at most two decimals, e.g. 37.5 (no grouping separators).")
                .contains("Billing period           11/01/2026 – 11/30/2026")
                .contains("37.25 h × €95.00")
                .contains("€3,538.75")
                .contains("plus 19 % VAT")
                .contains("Due date                 02/01/2027")
                .contains("Attachment               Tätigkeitsbericht 2026-11 (nachweis.pdf)");
    }

    @Test
    void limitsTheHoursToTheDecimalsOfTheHoursFormat() {
        format = new DisplayFormat(null, null, null, null, "#,##0.0", null, null, null);
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,25", "37,5", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a positive number with at most one decimal, e.g. 37,5 (no grouping separators).")
                .contains("37,5 h × 95,00 €");
    }

    @Test
    void acceptsOwnValues() {
        ScriptedConsole console = new ScriptedConsole("muster", "02.01.2027", "y", "11/2026", "y", "nachweis.pdf", "12,25", "y");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(prepared -> {
            assertThat(prepared.customer().id()).isEqualTo("muster");
            assertThat(prepared.invoice().buyer().customerNumber()).isEqualTo("10027");
            assertThat(prepared.invoice().invoiceDate()).isEqualTo(LocalDate.of(2027, 1, 2));
            assertThat(prepared.invoice().period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(prepared.invoice().period().to()).isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(prepared.invoice().item().quantity()).isEqualByComparingTo("12.25");
            assertThat(prepared.invoice().dueDate()).isEqualTo(LocalDate.of(2027, 1, 16));
        });
        assertThat(console.transcript()).contains("Billing period [12/2026]: 11/2026"); // default follows the date
    }

    @Test
    void asksAgainAfterInvalidInput() {
        ScriptedConsole console = new ScriptedConsole(
                "7", "2",                      // no customer 7
                "31.02.2026", "1.12.2026", "y", // no 31 February; not today
                "13/2026", "",                 // no month 13
                "fehlt.pdf", "nachweis.pdf",   // file does not exist
                "abc", "0", "8",               // hours must be a positive number
                "maybe", "yes");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a number from 1 to 2 or a customer ID.")
                .contains("Please enter a date like 09.11.2026 (9 November 2026).")
                .contains("Please enter a month like 10/2026 (October 2026).")
                .contains("Please enter a positive number with at most two decimals, e.g. 37,5 (no grouping separators).")
                .contains("File not found: " + workDir.resolve("fehlt.pdf"))
                .contains("Please enter y or n.");
        assertThat(generated).singleElement().satisfies(prepared -> {
            assertThat(prepared.customer().id()).isEqualTo("muster");
            assertThat(prepared.invoice().period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(prepared.invoice().item().quantity()).isEqualByComparingTo("8");
        });
    }

    @Test
    void acceptsTheCustomerIdInAnyCase() {
        assertThat(run(new ScriptedConsole("MUSTER", "", "", "nachweis.pdf", "1", ""))).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().extracting(prepared -> prepared.customer().id()).isEqualTo("muster");
    }

    @ParameterizedTest(name = "\"{0}\" → {1} h")
    @CsvSource({"8, 8", "'37,5', 37.5", "'37,25', 37.25", "'0,25', 0.25", "'160,00', 160"})
    void acceptsHoursWithAtMostTwoDecimals(String input, String expected) {
        assertThat(run(new ScriptedConsole("", "", "", "nachweis.pdf", input, ""))).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(prepared -> assertThat(prepared.invoice().item().quantity())
                .isEqualByComparingTo(expected));
    }

    @Test
    void moreThanTwoHundredHoursHaveToBeConfirmed() {
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "375", "", "200,25", "y", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Hours: 375\n"
                        + "⚠ 375,00 hours are more than 200,00 hours in one billing period.\n"
                        + "Continue anyway? [y/N]: \n"
                        + "Hours: 200,25\n"
                        + "⚠ 200,25 hours are more than 200,00 hours in one billing period.\n"
                        + "Continue anyway? [y/N]: y\n");
        assertThat(generated).singleElement().satisfies(prepared -> assertThat(prepared.invoice().item().quantity())
                .isEqualByComparingTo("200.25"));
    }

    @Test
    void twoHundredHoursAreNotAskedAbout() {
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "200", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript()).doesNotContain("Continue anyway?");
    }

    @ParameterizedTest(name = "\"{0}\" is rejected")
    @ValueSource(strings = {"37,555", "37.5", "37.25", "1e3", "-1", "+1", "1.000,5", "1,000.5", "1 000", ",5", "5,",
            "0,00"})
    void rejectsOtherHours(String input) {
        ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", input, "1", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a positive number with at most two decimals, e.g. 37,5 (no grouping separators).");
        assertThat(generated).singleElement().satisfies(prepared -> assertThat(prepared.invoice().item().quantity())
                .isEqualByComparingTo("1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"~/Downloads/okt.pdf", "~\\Downloads/okt.pdf"})
    void resolvesTildeInTheTimesheetPath(String path) throws IOException {
        Files.createDirectories(homeDir.resolve("Downloads"));
        Files.writeString(homeDir.resolve("Downloads/okt.pdf"), "%PDF-1.7");

        assertThat(run(new ScriptedConsole("", "", "", path, "1", ""))).isEqualTo(Outcome.CREATED);
        assertThat(attachment()).extracting(Attachment::fileName).isEqualTo("okt.pdf");
    }

    @Test
    void emptyTimesheetIsReportedAndAskedAgain() throws IOException {
        Files.createFile(workDir.resolve("leer.pdf"));
        ScriptedConsole console = new ScriptedConsole("", "", "", "leer.pdf", "nachweis.pdf", "1", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript()).contains("File is empty: " + workDir.resolve("leer.pdf"));
        assertThat(attachment()).extracting(Attachment::fileName).isEqualTo("nachweis.pdf");
    }

    @Test
    void unreadableTimesheetIsReportedAndAskedAgain() throws IOException {
        Path file = Files.writeString(workDir.resolve("gesperrt.pdf"), "%PDF-1.7");
        Runnable restore = makeUnreadable(file);
        try {
            Assumptions.assumeFalse(Files.isReadable(file), "the file is still readable (e.g. running as root)");
            ScriptedConsole console = new ScriptedConsole("", "", "", "gesperrt.pdf", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Cannot read file: " + file + " (access denied)");
            assertThat(attachment()).extracting(Attachment::fileName).isEqualTo("nachweis.pdf");
        } finally {
            restore.run();
        }
    }

    /**
     * Takes the read permission away from the owner of the file: with POSIX permissions on Linux and macOS, with
     * an ACL entry on Windows. Returns what gives it back, so that {@code @TempDir} can delete the file.
     */
    private static Runnable makeUnreadable(Path file) throws IOException {
        PosixFileAttributeView posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            Set<PosixFilePermission> permissions = posix.readAttributes().permissions();
            posix.setPermissions(Set.of());
            return () -> unchecked(() -> posix.setPermissions(permissions));
        }
        AclFileAttributeView acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl == null) {
            return Assumptions.abort("neither POSIX file permissions nor ACLs on this system");
        }
        List<AclEntry> entries = acl.getAcl();
        AclEntry denyRead = AclEntry.newBuilder().setType(AclEntryType.DENY).setPrincipal(acl.getOwner())
                .setPermissions(AclEntryPermission.READ_DATA).build();
        List<AclEntry> denied = new ArrayList<>(entries);
        denied.add(0, denyRead); // DENY entries only take effect before the ALLOW entries
        acl.setAcl(denied);
        return () -> unchecked(() -> acl.setAcl(entries));
    }

    private interface IoAction {
        void run() throws IOException;
    }

    private static void unchecked(IoAction action) {
        try {
            action.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Nested
    class Warnings {

        @Test
        void invoiceDateOtherThanTodayIsAskedAgainWhenDeclined() {
            ScriptedConsole console = new ScriptedConsole("", "14.11.2026", "", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Invoice date [13.11.2026]: 14.11.2026\n"
                            + "⚠ The invoice date 14.11.2026 is not today (13.11.2026).\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Invoice date [13.11.2026]: \n"
                            + "Billing period [10/2026]: ");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().invoiceDate()).isEqualTo(TODAY);
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void invoiceDateBeforeTheInvoiceWithThePreviousNumberHasToBeConfirmed() {
            Invoice previous = TestData.invoice("303");
            Buyer buyer = previous.buyer();
            archive.put("/invoices/Rechnung 303.pdf", InvoiceBuilder.copyOf(previous)
                    .buyer(new Buyer("Andere GmbH", buyer.address(), "K-0815", null, null))
                    .invoiceDate(LocalDate.of(2026, 11, 14)).dueDate(LocalDate.of(2026, 12, 14)).build());
            ScriptedConsole console = new ScriptedConsole("", "", "n", "14.11.2026", "y", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Invoice date [13.11.2026]: \n"
                            + "⚠ The invoice date 13.11.2026 is before the date of invoice 303 (14.11.2026), which has"
                            + " the previous number.\n"
                            + "Continue anyway? [y/N]: n\n"
                            + "Invoice date [13.11.2026]: 14.11.2026\n"
                            + "⚠ The invoice date 14.11.2026 is not today (13.11.2026).\n"
                            + "Continue anyway? [y/N]: y\n"
                            + "Billing period [10/2026]: ");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().invoiceDate())
                    .isEqualTo(LocalDate.of(2026, 11, 14));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void bothWarningsAboutTheInvoiceDateAreConfirmedOnce() {
            archive.put("/invoices/Rechnung 303.pdf", InvoiceBuilder.copyOf(TestData.invoice("303"))
                    .buyer(new Buyer("Andere GmbH", TestData.customer().address(), "K-0815", null, null)).build());
            ScriptedConsole console = new ScriptedConsole("", "1.11.2026", "y", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Invoice date [13.11.2026]: 1.11.2026\n"
                            + "⚠ The invoice date 01.11.2026 is not today (13.11.2026).\n"
                            + "⚠ The invoice date 01.11.2026 is before the date of invoice 303 (02.11.2026), which has"
                            + " the previous number.\n"
                            + "Continue anyway? [y/N]: y\n"
                            + "Billing period [10/2026]: ");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void aPreviousInvoiceThatCannotBeReadIsMentioned() {
            archive.unreadableByNumber.put("303", "/invoices/fremd.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Choice [1]: \n"
                    + "⚠ The dates are not checked against invoice 303 (the previous number): cannot read"
                    + " /invoices/fremd.pdf: the PDF contains no embedded factur-x.xml\n"
                    + "Invoice date [13.11.2026]: \n"
                    + "Billing period");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void invoiceDateOtherThanTodayCanBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("", "12.11.2026", "y", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().invoiceDate()).isEqualTo(LocalDate.of(2026, 11, 12));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void periodEndingAfterTheInvoiceDateIsAskedAgainWhenDeclined() {
            ScriptedConsole console = new ScriptedConsole("", "", "11/2026", "n", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: 11/2026\n"
                            + "⚠ The billing period 11/2026 ends after the invoice date 13.11.2026, "
                            + "so the service is not complete yet.\n"
                            + "Continue anyway? [y/N]: n\n"
                            + "Billing period [10/2026]: \n"
                            + "Timesheet (PDF): ");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().period())
                    .isEqualTo(InvoiceFactory.defaultPeriod(TODAY));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void periodStartingLongBeforeTheInvoiceDateCanBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("", "", "9/2026", "y", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains(
                    "⚠ The billing period 09/2026 starts more than 50 days before the invoice date 13.11.2026.");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().period().from())
                    .isEqualTo(LocalDate.of(2026, 9, 1));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        /** October 2026 with a confirmed invoice date: starts 50 days before 20 November, ends on 31 October. */
        @ParameterizedTest(name = "invoice date {0}: warning {1}")
        @CsvSource({"31.10.2026, false", "20.11.2026, false", "30.10.2026, true", "21.11.2026, true"})
        void periodWarningLimits(String invoiceDate, boolean warning) {
            ScriptedConsole console = warning
                    ? new ScriptedConsole("", invoiceDate, "y", "10/2026", "y", "nachweis.pdf", "1", "")
                    : new ScriptedConsole("", invoiceDate, "y", "10/2026", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript().contains("⚠ The billing period")).isEqualTo(warning);
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().period().from())
                    .isEqualTo(LocalDate.of(2026, 10, 1));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void existingInvoiceForTheMonthAbortsByDefault() {
            archive.put("/invoices/2026-11-02 … Rechnung 302 für 2026-10.pdf", TestData.invoice("302"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: \n"
                            + "⚠ There is already an invoice for Beispielkunde for 10/2026:\n"
                            + "  /invoices/2026-11-02 … Rechnung 302 für 2026-10.pdf\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Aborted, no invoice was created.");
            assertThat(generated).isEmpty();
        }

        @Test
        void existingInvoiceCanBeIgnored() {
            archive.put("/invoices/old.pdf", TestData.invoice("302"));

            assertThat(run(new ScriptedConsole("", "", "", "y", "nachweis.pdf", "1", ""))).isEqualTo(Outcome.CREATED);
        }

        @Test
        void allInvoicesThatAreNotCancelledAreNamed() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.invoice("302"));
            archive.put("/invoices/Rechnung 303.pdf", TestData.invoice("303"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "n");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .contains("⚠ There are already invoices for Beispielkunde for 10/2026:\n"
                            + "  /invoices/Rechnung 302.pdf\n"
                            + "  /invoices/Rechnung 303.pdf\n"
                            + "Continue anyway? [y/N]: n");
        }

        @Test
        void onlyTheInvoiceThatIsNotCancelledIsWarnedAbout() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.invoice("302"));
            archive.put("/invoices/Stornorechnung 310.pdf", cancellation("310", "302", LocalDate.of(2026, 11, 10)));
            archive.put("/invoices/Rechnung 311.pdf", TestData.invoice("311"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: \n"
                            + "⚠ There is already an invoice for Beispielkunde for 10/2026:\n"
                            + "  /invoices/Rechnung 311.pdf\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Aborted, no invoice was created.")
                    // whoever stops at the warning does not need the question
                    .doesNotContain("replace");
        }

        @Test
        void aFileThatCannotBeReadHasToBeConfirmed() {
            archive.putUnreadable("/invoices/fremd.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "", "y", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("⚠ Cannot read /invoices/fremd.pdf: the PDF contains no embedded factur-x.xml\n"
                            + "Continue anyway? [y/N]: y");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void aFileThatCannotBeReadAbortsByDefault() {
            archive.putUnreadable("/invoices/fremd.pdf");

            assertThat(run(new ScriptedConsole("", "", "", ""))).isEqualTo(Outcome.ABORTED);
            assertThat(generated).isEmpty();
        }

        @Test
        void aFileThatIsNotAPdfIsRejectedAndAskedAgain() throws IOException {
            Path text = Files.writeString(workDir.resolve("nachweis.txt"), "Stunden: 37,5");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.txt", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.txt\n  Not a PDF file: " + text + "\n");
            assertThat(attachment()).extracting(Attachment::fileName).isEqualTo("nachweis.pdf");
        }
    }

    /** The question whether the invoice replaces a cancelled invoice of the customer and month. */
    @Nested
    class Replacement {

        private static final LocalDate CANCELLATION_DATE = LocalDate.of(2026, 11, 10);

        @BeforeEach
        void storeACancelledInvoice() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.invoice("302"));
            archive.put("/invoices/Stornorechnung 310.pdf", cancellation("310", "302", CANCELLATION_DATE));
        }

        @Test
        void refersToTheChosenCancelledInvoiceAndItsCancellation() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: \n"
                            + "Does this invoice replace a cancelled invoice?\n"
                            + "  1) 302 of 02.11.2026, cancelled by 310 of 10.11.2026\n"
                            + "  2) No, a new independent invoice\n"
                            + "Choice: 1\n"
                            + "Timesheet (PDF): nachweis.pdf\n"
                            + "Hours: 1")
                    .contains("Replaces                 302 of 02.11.2026 (cancelled by 310 of 10.11.2026)\n"
                            + "Note                     Diese Rechnung ersetzt Rechnung 302 vom 02.11.2026, die mit"
                            + " Stornorechnung 310 vom 10.11.2026 storniert wurde.\n")
                    .doesNotContain("⚠")
                    .doesNotContain("ℹ");
            assertThat(generated).singleElement().extracting(PreparedInvoice::invoice).satisfies(invoice -> {
                assertThat(invoice.precedingInvoice())
                        .isEqualTo(new PrecedingInvoice("302", LocalDate.of(2026, 11, 2)));
                assertThat(invoice.note()).isEqualTo("Diese Rechnung ersetzt Rechnung 302 vom 02.11.2026, die mit"
                        + " Stornorechnung 310 vom 10.11.2026 storniert wurde.");
            });
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void aNewIndependentInvoiceRefersToNothing() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "2", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(PreparedInvoice::invoice).satisfies(invoice -> {
                assertThat(invoice.precedingInvoice()).isNull();
                assertThat(invoice.note()).isNull();
            });
            assertThat(console.transcript()).doesNotContain("Replaces").doesNotContain("Note   ");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void hasNoDefault() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "0", "3", "2", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Choice: \n  Please enter a number from 1 to 2.\n"
                            + "Choice: 0\n  Please enter a number from 1 to 2.\n"
                            + "Choice: 3\n  Please enter a number from 1 to 2.\n"
                            + "Choice: 2\n");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void listsAllCancelledInvoicesThatWereNotReplacedAndNotesTheReplacedOnes() {
            archive.put("/invoices/Rechnung 303.pdf", TestData.invoice("303"));
            archive.put("/invoices/Stornorechnung 311.pdf", cancellation("311", "303", LocalDate.of(2026, 11, 11)));
            archive.put("/invoices/Rechnung 301.pdf", TestData.invoice("301"));
            archive.put("/invoices/Stornorechnung 305.pdf", cancellation("305", "301", LocalDate.of(2026, 11, 3)));
            archive.put("/invoices/Rechnung 306.pdf", TestData.replacement("306", "301"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "y", "2", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: \n"
                            + "ℹ Invoice 301 for 10/2026 was cancelled by 305 and replaced by 306.\n"
                            + "⚠ There is already an invoice for Beispielkunde for 10/2026:\n"
                            + "  /invoices/Rechnung 306.pdf\n"
                            + "Continue anyway? [y/N]: y\n"
                            + "Does this invoice replace a cancelled invoice?\n"
                            + "  1) 302 of 02.11.2026, cancelled by 310 of 10.11.2026\n"
                            + "  2) 303 of 02.11.2026, cancelled by 311 of 11.11.2026\n"
                            + "  3) No, a new independent invoice\n"
                            + "Choice: 2\n");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().precedingInvoice())
                    .isEqualTo(new PrecedingInvoice("303", LocalDate.of(2026, 11, 2)));
        }

        @Test
        void noQuestionIfAllCancelledInvoicesWereReplaced() {
            archive.put("/invoices/Rechnung 311.pdf", TestData.replacement("311", "302"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "y", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("ℹ Invoice 302 for 10/2026 was cancelled by 310 and replaced by 311.\n")
                    .doesNotContain("Does this invoice replace");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().precedingInvoice())
                    .isNull();
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void aDateBeforeTheCancellationIsAnErrorAndTheDateIsAskedAgain() {
            archive.put("/invoices/Stornorechnung 310.pdf", cancellation("310", "302", LocalDate.of(2026, 11, 20)));
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "20.11.2026", "y", "1",
                    "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Choice: 1\n"
                            + "✘ The invoice date 13.11.2026 is before cancellation 310 of 20.11.2026.\n"
                            + "Invoice date [13.11.2026]: 20.11.2026\n"
                            + "⚠ The invoice date 20.11.2026 is not today (13.11.2026).\n"
                            + "Continue anyway? [y/N]: y\n"
                            + "Does this invoice replace a cancelled invoice?\n");
            assertThat(generated).singleElement().extracting(PreparedInvoice::invoice).satisfies(invoice -> {
                assertThat(invoice.invoiceDate()).isEqualTo(LocalDate.of(2026, 11, 20));
                assertThat(invoice.precedingInvoice().invoiceNumber()).isEqualTo("302");
            });
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void theDateOfTheCancellationIsAllowed() {
            archive.put("/invoices/Stornorechnung 310.pdf", cancellation("310", "302", TODAY));

            assertThat(run(new ScriptedConsole("", "", "", "1", "nachweis.pdf", "1", ""))).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().note()).asString()
                    .endsWith("Stornorechnung 310 vom 13.11.2026 storniert wurde.");
        }
    }

    /** Choosing the timesheet from a directory and checking its name and content (#116). */
    @Nested
    class TimesheetChoice {

        private static final Instant NEWEST = Instant.parse("2026-11-07T13:32:00Z");
        private static final String PATTERN = "Tätigkeitsbericht*{from:yyyy-MM}*.pdf";

        private Path downloads;

        @BeforeEach
        void configureTheDirectory() throws IOException {
            downloads = Files.createDirectories(homeDir.resolve("Downloads"));
            timesheetDir = downloads;
        }

        /** A PDF file whose content is "%PDF-1.7 " and the text, modified this many hours before {@link #NEWEST}. */
        private Path pdf(Path directory, String name, int hoursBefore, String text) throws IOException {
            Path file = Files.writeString(directory.resolve(name), "%PDF-1.7 " + text);
            Files.setLastModifiedTime(file, FileTime.from(NEWEST.minusSeconds(3600L * hoursBefore)));
            return file;
        }

        private Path pdf(String name, int hoursBefore) throws IOException {
            return pdf(downloads, name, hoursBefore, name);
        }

        /** The time of a file as the list shows it, in the time zone of the system. */
        private String modified(int hoursBefore) {
            ZonedDateTime time = NEWEST.minusSeconds(3600L * hoursBefore).atZone(ZoneId.systemDefault());
            return format.date(time.toLocalDate()) + " " + DateTimeFormatter.ofPattern("HH:mm").format(time);
        }

        /** The stand-in extracts the text after "%PDF-1.7 ". */
        private void extractTheText() {
            textExtractor = pdf -> new String(pdf, StandardCharsets.UTF_8).substring("%PDF-1.7 ".length());
        }

        @Test
        void listsTheNewestPdfFilesOfTheDirectoryAndEnterTakesTheNewest() throws IOException {
            pdf("Tätigkeitsbericht 2026-10 (1).pdf", 28);
            pdf("Tätigkeitsbericht 2026-10.pdf", 0);
            pdf("Scan.PDF", 50);
            pdf("notiz.txt", 1);
            pdf(".versteckt.pdf", 1);
            pdf(Files.createDirectories(downloads.resolve("alt")), "alt.pdf", 1, "alt");
            Files.createDirectories(downloads.resolve("ordner.pdf"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Billing period [10/2026]: \n"
                    + "Timesheet (~" + File.separator + "Downloads, newest first):\n"
                    + "  1  Tätigkeitsbericht 2026-10.pdf       " + modified(0) + "\n"
                    + "  2  Tätigkeitsbericht 2026-10 (1).pdf   " + modified(28) + "\n"
                    + "  3  Scan.PDF                            " + modified(50) + "\n"
                    + "Number or path [1]: \n"
                    + "Hours: 1\n");
            assertThat(attachment()).satisfies(attachment -> {
                assertThat(attachment.fileName()).isEqualTo("Tätigkeitsbericht 2026-10.pdf");
                assertThat(attachment.content()).asString().isEqualTo("%PDF-1.7 Tätigkeitsbericht 2026-10.pdf");
            });
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void aNumberChoosesAnotherFile() throws IOException {
            pdf("neu.pdf", 0);
            pdf("alt.pdf", 1);

            assertThat(run(new ScriptedConsole("", "", "", "2", "1", ""))).isEqualTo(Outcome.CREATED);
            assertThat(attachment().fileName()).isEqualTo("alt.pdf");
        }

        @Test
        void aPathCanStillBeEntered() throws IOException {
            pdf("neu.pdf", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(attachment().fileName()).isEqualTo("nachweis.pdf");
            assertThat(console.transcript()).doesNotContain("⚠");
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "3", "12345678901234567890"})
        void aNumberThatIsNotInTheListIsAskedAgain(String number) throws IOException {
            pdf("neu.pdf", 0);
            pdf("alt.pdf", 1);
            ScriptedConsole console = new ScriptedConsole("", "", "", number, "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Number or path [1]: " + number + "\n"
                    + "  Please enter a number from 1 to 2, or the path to the PDF file.\n"
                    + "Number or path [1]: \n");
            assertThat(attachment().fileName()).isEqualTo("neu.pdf");
        }

        @Test
        void listsAtMostTenFiles() throws IOException {
            for (int i = 1; i <= 12; i++) {
                pdf("bericht-" + i + ".pdf", i);
            }
            ScriptedConsole console = new ScriptedConsole("", "", "", "10", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("\n   1  bericht-1.pdf    " + modified(1) + "\n")
                    .contains("\n  10  bericht-10.pdf   " + modified(10) + "\n")
                    .doesNotContain("bericht-11.pdf")
                    .doesNotContain("bericht-12.pdf");
            assertThat(attachment().fileName()).isEqualTo("bericht-10.pdf");
        }

        @Test
        void aListedFileThatIsNotAPdfIsRejected() throws IOException {
            Path fake = Files.writeString(downloads.resolve("falsch.pdf"), "kein PDF");
            pdf("richtig.pdf", 1);
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "2", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Number or path [1]: \n  Not a PDF file: " + fake + "\n"
                    + "Number or path [1]: 2\n");
            assertThat(attachment().fileName()).isEqualTo("richtig.pdf");
        }

        @Test
        void listsOnlyTheFilesThatMatchTheFileNamePatternOfTheCustomer() throws IOException {
            timesheet = new TimesheetSelection(null, PATTERN, null, null, null, null);
            pdf("Tätigkeitsbericht 2026-09.pdf", 0);
            pdf("Rechnung 2026-10.pdf", 1);
            pdf("tätigkeitsbericht_2026-10.pdf", 2);
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("newest first):\n"
                    + "  1  tätigkeitsbericht_2026-10.pdf   " + modified(2) + "\n"
                    + "Number or path [1]: \n");
            assertThat(attachment().fileName()).isEqualTo("tätigkeitsbericht_2026-10.pdf");
        }

        @Test
        void theDirectoryOfTheCustomerOverridesTheDirectoryOfTheSettings() throws IOException {
            Path own = Files.createDirectories(homeDir.resolve("Timesheets/beispiel"));
            timesheet = new TimesheetSelection(own.toString(), null, null, null, null, null);
            pdf("neuer.pdf", 0);
            pdf(own, "eigener.pdf", 5, "eigener");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Timesheet (~" + File.separator + "Timesheets" + File.separator + "beispiel, newest first):")
                    .doesNotContain("neuer.pdf");
            assertThat(attachment().fileName()).isEqualTo("eigener.pdf");
        }

        @Test
        void aDirectoryOutsideTheHomeDirectoryIsShownAsItIs() throws IOException {
            timesheetDir = Files.createDirectories(workDir.resolve("nachweise"));
            pdf(timesheetDir, "bericht.pdf", 0, "bericht");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (" + timesheetDir + ", newest first):");
        }

        @Test
        void withoutAMatchingFileThePathIsAsked() throws IOException {
            timesheet = new TimesheetSelection(null, PATTERN, null, null, null, null);
            pdf("Tätigkeitsbericht 2026-09.pdf", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Billing period [10/2026]: \n"
                    + "ℹ No timesheet in ~" + File.separator + "Downloads matches \"Tätigkeitsbericht*2026-10*.pdf\".\n"
                    + "Timesheet (PDF): nachweis.pdf\n"
                    + "⚠ The file name \"nachweis.pdf\" does not match \"Tätigkeitsbericht*2026-10*.pdf\""
                    + " (timesheet.fileNamePattern of beispiel).\n"
                    + "Continue anyway? [y/N]: y\n"
                    + "Hours: 1\n");
            assertThat(attachment().fileName()).isEqualTo("nachweis.pdf");
        }

        @Test
        void withoutAnyPdfFileThePathIsAsked() throws IOException {
            pdf("notiz.txt", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ No timesheet in ~" + File.separator + "Downloads (no PDF file).\n"
                    + "Timesheet (PDF): nachweis.pdf\n"
                    + "Hours: 1\n");
        }

        @Test
        void aMissingDirectoryIsANote() {
            timesheetDir = homeDir.resolve("fehlt");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ The timesheet directory ~" + File.separator + "fehlt does not exist.\n"
                    + "Timesheet (PDF): nachweis.pdf\n");
        }

        @Test
        void withoutADirectoryThePathIsAskedAsBefore() {
            timesheetDir = null;
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Billing period [10/2026]: \nTimesheet (PDF): nachweis.pdf\n")
                    .doesNotContain("ℹ");
        }

        @Test
        void aPathThatDoesNotMatchThePatternIsAskedAgainWhenDeclined() throws IOException {
            timesheet = new TimesheetSelection(null, PATTERN, null, null, null, null);
            pdf("Tätigkeitsbericht 2026-10.pdf", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "n", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Number or path [1]: nachweis.pdf\n"
                    + "⚠ The file name \"nachweis.pdf\" does not match \"Tätigkeitsbericht*2026-10*.pdf\""
                    + " (timesheet.fileNamePattern of beispiel).\n"
                    + "Continue anyway? [y/N]: n\n"
                    + "Timesheet (~" + File.separator + "Downloads, newest first):\n"
                    + "  1  Tätigkeitsbericht 2026-10.pdf   " + modified(0) + "\n"
                    + "Number or path [1]: \n"
                    + "Hours: 1\n");
            assertThat(attachment().fileName()).isEqualTo("Tätigkeitsbericht 2026-10.pdf");
        }

        @Test
        void aPathThatMatchesThePatternIsNoWarning() throws IOException {
            timesheet = new TimesheetSelection(null, PATTERN, null, null, null, null);
            timesheetDir = null;
            pdf(workDir, "Tätigkeitsbericht 2026-10.pdf", 0, "");
            ScriptedConsole console = new ScriptedConsole("", "", "", "Tätigkeitsbericht 2026-10.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("⚠");
        }

        @Test
        void checksTheContentOfTheChosenTimesheet() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH", "{from:MMMM yyyy}"), null, null, null);
            extractTheText();
            pdf(downloads, "oktober.pdf", 0, "Beispiel\nGMBH Zeitraum: Oktober 2026");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("⚠");
            assertThat(attachment().fileName()).isEqualTo("oktober.pdf");
        }

        @Test
        void aMissingTextIsAWarningAndTheTimesheetIsAskedAgainWhenDeclined() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH", "{from:MMMM yyyy}"), null, null, null);
            extractTheText();
            pdf(downloads, "september.pdf", 0, "Beispiel GmbH, September 2026");
            pdf(downloads, "oktober.pdf", 1, "Beispiel GmbH, Oktober 2026");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "n", "2", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Number or path [1]: \n"
                    + "⚠ The timesheet does not contain \"Oktober 2026\".\n"
                    + "Continue anyway? [y/N]: n\n"
                    + "Timesheet (~" + File.separator + "Downloads, newest first):\n");
            assertThat(attachment().fileName()).isEqualTo("oktober.pdf");
        }

        @Test
        void aMissingTextCanBeConfirmed() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH", "Projekt X"), null, null, null);
            extractTheText();
            pdf(downloads, "bericht.pdf", 0, "Muster AG");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("⚠ The timesheet does not contain \"Beispiel GmbH\", \"Projekt X\".\n"
                            + "Continue anyway? [y/N]: y\n");
            assertThat(attachment().fileName()).isEqualTo("bericht.pdf");
        }

        @Test
        void allWarningsAreConfirmedTogether() {
            timesheet = new TimesheetSelection(null, PATTERN, List.of("Beispiel GmbH"), null, null, null);
            extractTheText();
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "⚠ The file name \"nachweis.pdf\" does not match \"Tätigkeitsbericht*2026-10*.pdf\""
                    + " (timesheet.fileNamePattern of beispiel).\n"
                    + "⚠ The timesheet does not contain \"Beispiel GmbH\".\n"
                    + "Continue anyway? [y/N]: y\n");
        }

        @Test
        void aTimesheetWithoutTextIsAWarning() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), null, null, null);
            textExtractor = pdf -> " \n";
            pdf("scan.pdf", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The timesheet contains no text that can be read (e.g. a scan),"
                    + " so its content cannot be checked.\nContinue anyway? [y/N]: y\n");
        }

        @Test
        void aTimesheetWhoseTextCannotBeReadIsAWarning() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), null, null, null);
            textExtractor = pdf -> {
                throw new InvoiceValidationException("the PDF is password-protected");
            };
            pdf("gesperrt.pdf", 0);
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The content of the timesheet cannot be checked: the PDF is"
                    + " password-protected.\nContinue anyway? [y/N]: y\n");
        }

        @Test
        void withoutTextsToCheckTheTextIsNotExtracted() throws IOException {
            timesheet = new TimesheetSelection(null, PATTERN, null, null, null, null);
            textExtractor = pdf -> {
                throw new AssertionError("the text must not be extracted");
            };
            pdf("Tätigkeitsbericht 2026-10.pdf", 0);

            assertThat(run(new ScriptedConsole("", "", "", "", "1", ""))).isEqualTo(Outcome.CREATED);
        }

        @Test
        void theTimesheetIsChosenTheSameWayInADryRun() throws IOException {
            dryRun = true;
            timesheet = new TimesheetSelection(null, PATTERN, List.of("Beispiel GmbH"), null, null, null);
            extractTheText();
            pdf(downloads, "Tätigkeitsbericht 2026-10.pdf", 0, "Muster AG");
            ScriptedConsole console = new ScriptedConsole("", "", "", "", "y", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The timesheet does not contain \"Beispiel GmbH\".");
            assertThat(dryRuns).singleElement().satisfies(prepared -> assertThat(
                    prepared.invoice().attachments().get(0).fileName()).isEqualTo("Tätigkeitsbericht 2026-10.pdf"));
        }
    }

    @Nested
    class HoursFromTheTimesheet {

        private static final String HOURS_PATTERN = "Summe {hours}";

        @BeforeEach
        void configureThePattern() {
            timesheet = new TimesheetSelection(null, null, null, HOURS_PATTERN, null, null);
            // the stand-in extracts the text after "%PDF-1.7 "
            textExtractor = pdf -> new String(pdf, StandardCharsets.UTF_8).substring("%PDF-1.7 ".length());
        }

        private void timesheetText(String text) throws IOException {
            Files.writeString(workDir.resolve("nachweis.pdf"), "%PDF-1.7 " + text);
        }

        private BigDecimal quantity() {
            assertThat(generated).hasSize(1);
            return generated.get(0).invoice().item().quantity();
        }

        @Test
        void theHoursFoundAreTheDefaultAndEnterTakesThem() throws IOException {
            timesheetText("Stundennachweis 10/2026\nSumme\n37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "ℹ Hours in the timesheet: 37,5 (\"Summe 37:30\")\n"
                    + "Hours [37,5]: \n"
                    + DialogSupport.LINE + "\nInvoice no. 304").doesNotContain("⚠");
            assertThat(quantity()).isEqualByComparingTo("37.5");
        }

        @ParameterizedTest(name = "\"{0}\" → [{1}]")
        @CsvSource(delimiter = '|', value = {"Summe 40|40", "Summe 37.25|37,25", "Summe 37,5|37,5", "Summe 8:06|8,1"})
        void theDefaultIsShownInTheInputFormat(String text, String shown) throws IOException {
            timesheetText(text);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Hours in the timesheet: " + shown + " (\"" + text + "\")\n"
                    + "Hours [" + shown + "]: \n");
        }

        @Test
        void theDefaultUsesTheDecimalSeparatorOfTheFormat() throws IOException {
            format = new DisplayFormat(null, null, null, null, "#,##0.0#", null, ".", ",");
            timesheetText("Summe 37,5");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Hours [37.5]: \n");
        }

        @Test
        void otherHoursHaveToBeConfirmedAndAreAskedAgainWhenDeclined() throws IOException {
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "40", "", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Hours [37,5]: 40\n"
                    + "⚠ 40,00 hours differ from the 37,50 hours in the timesheet.\n"
                    + "Continue anyway? [y/N]: \n"
                    + "Hours [37,5]: \n"
                    + DialogSupport.LINE + "\nInvoice no. 304");
            assertThat(quantity()).isEqualByComparingTo("37.5");
        }

        @Test
        void otherHoursCanBeConfirmed() throws IOException {
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "40", "y", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(quantity()).isEqualByComparingTo("40");
        }

        @Test
        void theSameHoursTypedDifferentlyAreNoWarning() throws IOException {
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,50", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("⚠");
            assertThat(quantity()).isEqualByComparingTo("37.5");
        }

        @Test
        void bothWarningsAreConfirmedTogether() throws IOException {
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "375", "y", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Hours [37,5]: 375\n"
                    + "⚠ 375,00 hours differ from the 37,50 hours in the timesheet.\n"
                    + "⚠ 375,00 hours are more than 200,00 hours in one billing period.\n"
                    + "Continue anyway? [y/N]: y\n");
            assertThat(quantity()).isEqualByComparingTo("375");
        }

        @Test
        void aDefaultOfMoreThanTwoHundredHoursHasToBeConfirmed() throws IOException {
            timesheetText("Summe 210");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "n", "21", "y", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Hours [210]: \n"
                    + "⚠ 210,00 hours are more than 200,00 hours in one billing period.\n"
                    + "Continue anyway? [y/N]: n\n"
                    + "Hours [210]: 21\n"
                    + "⚠ 21,00 hours differ from the 210,00 hours in the timesheet.\n"
                    + "Continue anyway? [y/N]: y\n");
            assertThat(quantity()).isEqualByComparingTo("21");
        }

        @Test
        void withoutAMatchThereIsANoteAndNoDefault() throws IOException {
            timesheetText("Stundennachweis 10/2026\nGesamt 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "ℹ No hours found in the timesheet (\"Summe {hours}\").\n"
                    + "Hours: \n"
                    + "  Please enter a positive number")
                    .doesNotContain("⚠");
            assertThat(quantity()).isEqualByComparingTo("37.5");
        }

        @Test
        void theSameHoursFoundSeveralTimesAreOneDefault() throws IOException {
            timesheetText("Seite 1 Summe 37.5\nSeite 2 Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Hours in the timesheet: 37,5 (\"Summe 37.5\")\n"
                    + "Hours [37,5]: \n");
        }

        @Test
        void differentHoursAreANoteAndNoDefault() throws IOException {
            timesheetText("Woche 1 Summe 10\nSumme 37,5\nSumme 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Different hours in the timesheet: \"Summe 10\", \"Summe 37,5\".\n"
                    + "Hours: 37,5\n").doesNotContain("⚠");
        }

        @ParameterizedTest(name = "\"{0}\" is not used")
        @CsvSource(delimiter = '|', value = {
                "Summe 37:10|37:10|more than two decimals",
                "Summe 37.255|37.255|more than two decimals",
                "Summe 37:75|37:75|the minutes must be less than 60",
                "Summe 0:00|0:00|the hours must be positive",
                "Summe 0|0|the hours must be positive"})
        void hoursThatCannotBeTypedAreANoteAndNoDefault(String text, String value, String reason) throws IOException {
            timesheetText(text);
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Hours in the timesheet: " + value + " (\"" + text
                    + "\"), not used: " + reason + ".\n"
                    + "Hours: 37\n").doesNotContain("⚠");
        }

        @Test
        void theDecimalsOfTheHoursFormatLimitTheDefault() throws IOException {
            format = new DisplayFormat(null, null, null, null, "#,##0.0", null, null, null);
            timesheetText("Summe 37.25");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Hours in the timesheet: 37.25 (\"Summe 37.25\"), not used:"
                    + " more than one decimal.\nHours: 37,5\n");
        }

        @Test
        void aTextThatCannotBeExtractedIsANote() {
            textExtractor = pdf -> {
                throw new InvoiceValidationException("the PDF is password-protected");
            };
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "ℹ The hours cannot be read from the timesheet: the PDF is password-protected.\n"
                    + "Hours: 37,5\n").doesNotContain("⚠");
        }

        @Test
        void aTimesheetWithoutTextIsANote() throws IOException {
            timesheetText(" \n");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "ℹ The timesheet contains no text that can be read (e.g. a scan), so the hours cannot be read"
                    + " from it.\nHours: 37,5\n").doesNotContain("⚠");
        }

        @Test
        void withMustContainATextThatCannotBeExtractedIsOnlyTheWarning() {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), HOURS_PATTERN, null, null);
            textExtractor = pdf -> {
                throw new InvoiceValidationException("the PDF is password-protected");
            };
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "y", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The content of the timesheet cannot be checked: the PDF is"
                    + " password-protected.\nContinue anyway? [y/N]: y\nHours: 37,5\n").doesNotContain("ℹ");
        }

        @Test
        void theTextIsExtractedOnceForBothChecks() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), HOURS_PATTERN, null, null);
            timesheetText("Beispiel GmbH Summe 8");
            List<byte[]> extracted = new ArrayList<>();
            PdfTextExtractor extractor = textExtractor;
            textExtractor = pdf -> {
                extracted.add(pdf);
                return extractor.extractText(pdf);
            };
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(extracted).hasSize(1);
            assertThat(quantity()).isEqualByComparingTo("8");
        }

        @Test
        void theHoursAreReadFromTheTimesheetThatIsFinallyChosen() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), HOURS_PATTERN, null, null);
            Files.writeString(workDir.resolve("muster.pdf"), "%PDF-1.7 Muster AG Summe 10");
            timesheetText("Beispiel GmbH Summe 20");
            ScriptedConsole console = new ScriptedConsole("", "", "", "muster.pdf", "n", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\n"
                    + "ℹ Hours in the timesheet: 20 (\"Summe 20\")\n"
                    + "Hours [20]: \n").doesNotContain("Summe 10");
            assertThat(quantity()).isEqualByComparingTo("20");
            assertThat(attachment().fileName()).isEqualTo("nachweis.pdf");
        }

        @Test
        void theHoursOfAConfirmedTimesheetAreUsed() throws IOException {
            timesheet = new TimesheetSelection(null, null, List.of("Beispiel GmbH"), HOURS_PATTERN, null, null);
            timesheetText("Muster AG Summe 10");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "y", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Continue anyway? [y/N]: y\n"
                    + "ℹ Hours in the timesheet: 10 (\"Summe 10\")\n"
                    + "Hours [10]: \n");
        }

        @Test
        void withoutAPatternTheHoursAreAskedAsBefore() throws IOException {
            timesheet = TimesheetSelection.NONE;
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "37,5", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Timesheet (PDF): nachweis.pdf\nHours: 37,5\n")
                    .doesNotContain("ℹ");
        }

        @Test
        void theDefaultIsTheSameInADryRun() throws IOException {
            dryRun = true;
            timesheetText("Summe 37:30");
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Hours [37,5]: \n");
            assertThat(dryRuns).singleElement().satisfies(prepared -> assertThat(prepared.invoice().item().quantity())
                    .isEqualByComparingTo("37.5"));
        }
    }

    @Nested
    class Endings {

        @Test
        void declinedConfirmationGeneratesNothing() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "n");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(generated).isEmpty();
            assertThat(nextNumber).isEqualTo(304);
        }

        @Test
        void abortWithCtrlCOrCtrlD() {
            ScriptedConsole console = new ScriptedConsole("", "");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript()).endsWith("Aborted, no invoice was created.");
        }

        @Test
        void failedGenerationShowsTheFindings() {
            archive.findings = "error: BR-CO-15 …\nthe PDF is not PDF/A-3b compliant";
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .endsWith("Creating the invoice …\n"
                            + "✘ The invoice cannot be created:\n"
                            + "  - error: BR-CO-15 …\n"
                            + "  - the PDF is not PDF/A-3b compliant\n"
                            + "No invoice was stored; the invoice number is still free.");
            assertThat(generated).isEmpty();
            assertThat(nextNumber).isEqualTo(304);
        }

        @Test
        void anotherInvoiceInBetweenIsAnError() {
            // the first call looks for the invoice with the previous number, the second prepares the invoice
            anotherInvoiceAfterPeek = 2;
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript()).contains(
                    "invoice number 304 is no longer the next number (now 305); please start again");
            assertThat(generated).isEmpty();
        }
    }

    @Nested
    class ReferencesTest {

        @Test
        void areNotAskedIfNoneIsConfigured() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("References").doesNotContain("Order number");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().references())
                    .isEqualTo(References.NONE);
        }

        @Test
        void configuredValuesAreTheDefaults() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "", "", "", "", "");

            assertThat(run(console, TestData.references())).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("References (Enter keeps the value in brackets, - leaves the reference out):")
                    .contains("Contract [Vertrag vom 15.01.2026]: ")
                    .contains("Order number [4500012345]: ")
                    .contains("Buyer reference [ABC-123]: ")
                    .contains("Supplier number [70001234]: ")
                    .contains("Contract                 Vertrag vom 15.01.2026")
                    .contains("Order number             4500012345")
                    .contains("Buyer reference          ABC-123")
                    .contains("Supplier number          70001234");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().references())
                    .isEqualTo(TestData.invoiceReferences());
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void canBeChangedOrLeftOut() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1",
                    "  Vertrag Nr. 7  ", "-", "", " - ", "");

            assertThat(run(console, TestData.references())).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().references())
                    .isEqualTo(new References("Vertrag Nr. 7", null, "ABC-123",
                            null));
            assertThat(console.transcript())
                    .contains("Contract                 Vertrag Nr. 7")
                    .doesNotContain("Order number             ")
                    .doesNotContain("Supplier number          ");
        }

        @Test
        void askIsAskedWithoutDefaultAndOnlyConfiguredOnesAreAsked() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "4500099999", "", "");

            ConfiguredReferences configured = new ConfiguredReferences(null, ConfiguredReferences.ASK, null, ConfiguredReferences.ASK);
            assertThat(run(console, configured)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Order number: 4500099999")
                    .contains("Supplier number: ")
                    .doesNotContain("Contract")
                    .doesNotContain("Buyer reference")
                    .doesNotContain("<ask>");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().references())
                    .isEqualTo(new References(null, "4500099999", null, null));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void askItselfIsNotAValidAnswer() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "nachweis.pdf", "1", "<ask>", "-", "");

            assertThat(run(console, new ConfiguredReferences(null, ConfiguredReferences.ASK, null, null))).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Please enter the reference, or - to leave it out.");
            assertThat(generated).singleElement().extracting(prepared -> prepared.invoice().references())
                    .isEqualTo(References.NONE);
        }
    }
}
