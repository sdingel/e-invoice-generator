package de.steffendingel.einvoicegenerator.cli;

import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.InvoiceService;
import de.steffendingel.einvoicegenerator.cli.InteractiveDialog.Outcome;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.Timesheet;
import de.steffendingel.einvoicegenerator.model.ValidationResult;
import de.steffendingel.einvoicegenerator.numbering.InvoiceNumberSource;
import de.steffendingel.einvoicegenerator.pdf.PdfAValidator;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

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
    private final List<Invoice> generated = archive.stored;
    private final List<Invoice> dryRuns = archive.dryRuns;
    private boolean dryRun;
    private final List<Timesheet> attachedTimesheets = new ArrayList<>();
    private long nextNumber = 304;
    private PdfAValidator pdfAValidator = pdf -> ValidationResult.valid("PDF/A-3b compliant");
    private ValidationResult eInvoiceResult = ValidationResult.valid("valid e-invoice");
    private InvoiceFormat format = InvoiceFormat.defaults();
    private TimesheetLabel timesheetLabel = new TimesheetLabel(null);

    @BeforeEach
    void createTimesheet() throws IOException {
        Files.writeString(workDir.resolve("nachweis.pdf"), "%PDF timesheet");
    }

    private InvoiceService service() {
        InvoiceNumberSource numbers = new InvoiceNumberSource() {
            @Override
            public String peekNext() {
                return String.valueOf(nextNumber);
            }

            @Override
            public void markUsed(String number) {
                nextNumber++;
            }
        };
        return new InvoiceService(numbers, new InvoiceCalculator(TestData.seller(), format, new PaymentNote(null), new CancellationNote(null),
                Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY),
                (invoice, labels) -> "<html/>", xhtml -> "PDF".getBytes(),
                (pdf, expected) -> ValidationResult.valid("text ok"), format,
                (base, attachments) -> {
                    StringBuilder merged = new StringBuilder(new String(base));
                    attachments.forEach(pdf -> merged.append(new String(pdf)));
                    return merged.toString().getBytes();
                },
                pdfAValidator,
                (invoice, timesheets) -> {
                    attachedTimesheets.addAll(timesheets);
                    return "<xml/>".getBytes();
                },
                (pdf, xml) -> pdf, eInvoice -> eInvoiceResult, archive, archive.reader());
    }

    /** The first customer has no references, so that no references are asked. */
    private Outcome run(ScriptedConsole console) {
        return run(console, References.NONE);
    }

    /** With the given configured references of the first customer. */
    private Outcome run(ScriptedConsole console, References references) {
        Customer second = new Customer("muster", "Muster AG", null, TestData.customer().address(), null, null,
                new BigDecimal("110"), 14, "Softwareentwicklung", null, null);
        return new InteractiveDialog(service(), List.of(TestData.customerWithReferences(references), second), console,
                TODAY, workDir, homeDir, format, timesheetLabel, dryRun).run();
    }

    @Test
    void labelsTheTimesheetAsConfigured() {
        timesheetLabel = new TimesheetLabel("Stundenzettel {period}");
        ScriptedConsole console = new ScriptedConsole("", "", "9/2026", "y", "37,5", "nachweis.pdf", "");

        Outcome outcome = run(console);

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(attachedTimesheets).singleElement()
                .satisfies(timesheet -> assertThat(timesheet.label()).isEqualTo("Stundenzettel 09/2026"));
        assertThat(console.transcript()).contains("Attachment               Stundenzettel 09/2026 (nachweis.pdf)");
    }

    @Test
    void createsAnInvoiceWithTheDefaults() {
        ScriptedConsole console = new ScriptedConsole("", "", "", "37,5", "nachweis.pdf", "");

        Outcome outcome = run(console);

        assertThat(outcome).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(invoice -> {
            assertThat(invoice.customer().id()).isEqualTo("beispiel");
            assertThat(invoice.invoiceDate()).isEqualTo(TODAY);
            assertThat(invoice.period()).isEqualTo(BillingPeriod.previousMonthOf(TODAY));
            assertThat(invoice.hours()).isEqualByComparingTo("37.5");
            assertThat(invoice.number()).isEqualTo("304");
        });
        assertThat(attachedTimesheets).singleElement().satisfies(timesheet -> {
            assertThat(timesheet.label()).isEqualTo("Tätigkeitsnachweis 10/2026");
            assertThat(timesheet.fileName()).isEqualTo("nachweis.pdf");
        });
        assertThat(console.transcript())
                .contains("Invoice date [13.11.2026]: ")
                .contains("Billing period [10/2026]: ")
                .contains("Invoice no. 304 to Beispiel GmbH")
                .contains("37,50 h × 95,00 €")
                .contains("4.239,38 €")
                .contains("plus 19 % VAT")
                .contains("Due date                 13.12.2026")
                .contains("Payment note             Zahlbar bis 13.12.2026 ohne Abzug.")
                .contains("✔ ⑥ PDF/A-3b checked")
                .contains("✔ ⑪ Invoice number incremented")
                .contains("Invoice created: /invoices/Rechnung 304.pdf")
                .doesNotContainIgnoringCase("dry run");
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
            ScriptedConsole console = new ScriptedConsole("", "", "", "37,5", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(generated).isEmpty();
            assertThat(dryRuns).singleElement().extracting(Invoice::number).isEqualTo("304");
            assertThat(nextNumber).isEqualTo(304);
            assertThat(console.transcript())
                    .startsWith("Dry run: the invoice is stored with the suffix -dry-run, the invoice counter is not"
                            + " changed.")
                    .contains("Invoice no. 304 to Beispiel GmbH")
                    .contains("Create the invoice (dry run)? [Y/n]: ")
                    .contains("✔ ⑩ Invoice stored")
                    .contains("– ⑪ Invoice number not incremented (dry run)")
                    .doesNotContain("✔ ⑪")
                    .contains("Dry run created: /invoices/Rechnung 304-dry-run.pdf")
                    .contains("The invoice counter was not changed; the next invoice gets number 304 again.")
                    .doesNotContain("Invoice created");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void doesNotWarnAboutAnExistingInvoice() {
            archive.put("/invoices/old.pdf", TestData.storedInvoice("302"));
            archive.putUnreadable("/invoices/kaputt.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "", "37,5", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("There is already an invoice").doesNotContain("kaputt");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void storesNothingIfACheckFails() {
            eInvoiceResult = ValidationResult.invalid("invalid e-invoice", List.of("BR-CO-15"));

            assertThat(run(new ScriptedConsole("", "", "", "37,5", "nachweis.pdf", ""))).isEqualTo(Outcome.FAILED);
            assertThat(dryRuns).isEmpty();
        }
    }

    @Test
    void readsAndShowsEverythingInTheConfiguredFormats() {
        format = new InvoiceFormat("MM/dd/yyyy", null, "yyyy-MM", "€#,##0.00", "#,##0.0#", "0 %", ".", ",");
        ScriptedConsole console = new ScriptedConsole("", "1/2/2027", "y", "2026-11", "y", "37,5", "37.25", "nachweis.pdf", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(invoice -> {
            assertThat(invoice.invoiceDate()).isEqualTo(LocalDate.of(2027, 1, 2));
            assertThat(invoice.period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(invoice.hours()).isEqualByComparingTo("37.25");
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
                .contains("Attachment               Tätigkeitsnachweis 2026-11 (nachweis.pdf)");
    }

    @Test
    void limitsTheHoursToTheDecimalsOfTheHoursFormat() {
        format = new InvoiceFormat(null, null, null, null, "#,##0.0", null, null, null);
        ScriptedConsole console = new ScriptedConsole("", "", "", "37,25", "37,5", "nachweis.pdf", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a positive number with at most one decimal, e.g. 37,5 (no grouping separators).")
                .contains("37,5 h × 95,00 €");
    }

    @Test
    void acceptsOwnValues() {
        ScriptedConsole console = new ScriptedConsole("muster", "02.01.2027", "y", "11/2026", "y", "12,25", "nachweis.pdf", "y");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(invoice -> {
            assertThat(invoice.customer().id()).isEqualTo("muster");
            assertThat(invoice.invoiceDate()).isEqualTo(LocalDate.of(2027, 1, 2));
            assertThat(invoice.period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(invoice.period().to()).isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(invoice.hours()).isEqualByComparingTo("12.25");
            assertThat(invoice.dueDate()).isEqualTo(LocalDate.of(2027, 1, 16));
        });
        assertThat(console.transcript()).contains("Billing period [12/2026]: 11/2026"); // default follows the date
    }

    @Test
    void asksAgainAfterInvalidInput() {
        ScriptedConsole console = new ScriptedConsole(
                "7", "2",                      // no customer 7
                "31.02.2026", "1.12.2026", "y", // no 31 February; not today
                "13/2026", "",                 // no month 13
                "abc", "0", "8",               // hours must be a positive number
                "fehlt.pdf", "nachweis.pdf",   // file does not exist
                "maybe", "yes");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a number from 1 to 2 or a customer ID.")
                .contains("Please enter a date like 09.11.2026 (9 November 2026).")
                .contains("Please enter a month like 10/2026 (October 2026).")
                .contains("Please enter a positive number with at most two decimals, e.g. 37,5 (no grouping separators).")
                .contains("File not found: " + workDir.resolve("fehlt.pdf"))
                .contains("Please enter y or n.");
        assertThat(generated).singleElement().satisfies(invoice -> {
            assertThat(invoice.customer().id()).isEqualTo("muster");
            assertThat(invoice.period().from()).isEqualTo(LocalDate.of(2026, 11, 1));
            assertThat(invoice.hours()).isEqualByComparingTo("8");
        });
    }

    @Test
    void acceptsTheCustomerIdInAnyCase() {
        assertThat(run(new ScriptedConsole("MUSTER", "", "", "1", "nachweis.pdf", ""))).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().extracting(invoice -> invoice.customer().id()).isEqualTo("muster");
    }

    @ParameterizedTest(name = "\"{0}\" → {1} h")
    @CsvSource({"8, 8", "'37,5', 37.5", "'37,25', 37.25", "'0,25', 0.25", "'160,00', 160"})
    void acceptsHoursWithAtMostTwoDecimals(String input, String expected) {
        assertThat(run(new ScriptedConsole("", "", "", input, "nachweis.pdf", ""))).isEqualTo(Outcome.CREATED);
        assertThat(generated).singleElement().satisfies(invoice -> assertThat(invoice.hours()).isEqualByComparingTo(expected));
    }

    @ParameterizedTest(name = "\"{0}\" is rejected")
    @ValueSource(strings = {"37,555", "37.5", "37.25", "1e3", "-1", "+1", "1.000,5", "1,000.5", "1 000", ",5", "5,",
            "0,00"})
    void rejectsOtherHours(String input) {
        ScriptedConsole console = new ScriptedConsole("", "", "", input, "1", "nachweis.pdf", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Please enter a positive number with at most two decimals, e.g. 37,5 (no grouping separators).");
        assertThat(generated).singleElement().satisfies(invoice -> assertThat(invoice.hours()).isEqualByComparingTo("1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"~/Downloads/okt.pdf", "~\\Downloads/okt.pdf"})
    void resolvesTildeInTheTimesheetPath(String path) throws IOException {
        Files.createDirectories(homeDir.resolve("Downloads"));
        Files.writeString(homeDir.resolve("Downloads/okt.pdf"), "%PDF");

        assertThat(run(new ScriptedConsole("", "", "", "1", path, ""))).isEqualTo(Outcome.CREATED);
        assertThat(attachedTimesheets).singleElement().extracting(Timesheet::fileName).isEqualTo("okt.pdf");
    }

    @Test
    void emptyTimesheetIsReportedAndAskedAgain() throws IOException {
        Files.createFile(workDir.resolve("leer.pdf"));
        ScriptedConsole console = new ScriptedConsole("", "", "", "1", "leer.pdf", "nachweis.pdf", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript()).contains("File is empty: " + workDir.resolve("leer.pdf"));
        assertThat(attachedTimesheets).singleElement().extracting(Timesheet::fileName).isEqualTo("nachweis.pdf");
    }

    @Test
    void unreadableTimesheetIsReportedAndAskedAgain() throws IOException {
        Path file = Files.writeString(workDir.resolve("gesperrt.pdf"), "%PDF");
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        } catch (UnsupportedOperationException e) {
            Assumptions.abort("no POSIX file permissions on this system");
        }
        Assumptions.assumeFalse(Files.isReadable(file), "the file is still readable (e.g. running as root)");
        ScriptedConsole console = new ScriptedConsole("", "", "", "1", "gesperrt.pdf", "nachweis.pdf", "");

        assertThat(run(console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript()).contains("Cannot read file: " + file + " (access denied)");
        assertThat(attachedTimesheets).singleElement().extracting(Timesheet::fileName).isEqualTo("nachweis.pdf");
    }

    @Nested
    class Warnings {

        @Test
        void invoiceDateOtherThanTodayIsAskedAgainWhenDeclined() {
            ScriptedConsole console = new ScriptedConsole("", "14.11.2026", "", "", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Invoice date [13.11.2026]: 14.11.2026\n"
                            + "⚠ The invoice date 14.11.2026 is not today (13.11.2026).\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Invoice date [13.11.2026]: \n"
                            + "Billing period [10/2026]: ");
            assertThat(generated).singleElement().extracting(Invoice::invoiceDate).isEqualTo(TODAY);
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void invoiceDateOtherThanTodayCanBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("", "12.11.2026", "y", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(Invoice::invoiceDate).isEqualTo(LocalDate.of(2026, 11, 12));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void periodEndingAfterTheInvoiceDateIsAskedAgainWhenDeclined() {
            ScriptedConsole console = new ScriptedConsole("", "", "11/2026", "n", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: 11/2026\n"
                            + "⚠ The billing period 11/2026 ends after the invoice date 13.11.2026, "
                            + "so the service is not complete yet.\n"
                            + "Continue anyway? [y/N]: n\n"
                            + "Billing period [10/2026]: \n"
                            + "Hours: ");
            assertThat(generated).singleElement().extracting(Invoice::period)
                    .isEqualTo(BillingPeriod.previousMonthOf(TODAY));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void periodStartingLongBeforeTheInvoiceDateCanBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("", "", "9/2026", "y", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains(
                    "⚠ The billing period 09/2026 starts more than 50 days before the invoice date 13.11.2026.");
            assertThat(generated).singleElement().extracting(invoice -> invoice.period().from())
                    .isEqualTo(LocalDate.of(2026, 9, 1));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        /** October 2026 with a confirmed invoice date: starts 50 days before 20 November, ends on 31 October. */
        @ParameterizedTest(name = "invoice date {0}: warning {1}")
        @CsvSource({"31.10.2026, false", "20.11.2026, false", "30.10.2026, true", "21.11.2026, true"})
        void periodWarningLimits(String invoiceDate, boolean warning) {
            ScriptedConsole console = warning
                    ? new ScriptedConsole("", invoiceDate, "y", "10/2026", "y", "1", "nachweis.pdf", "")
                    : new ScriptedConsole("", invoiceDate, "y", "10/2026", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript().contains("⚠ The billing period")).isEqualTo(warning);
            assertThat(generated).singleElement().extracting(invoice -> invoice.period().from())
                    .isEqualTo(LocalDate.of(2026, 10, 1));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void existingInvoiceForTheMonthAbortsByDefault() {
            archive.put("/invoices/2026-11-02 … Rechnung 302 für 2026-10.pdf", TestData.storedInvoice("302"));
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
            archive.put("/invoices/old.pdf", TestData.storedInvoice("302"));

            assertThat(run(new ScriptedConsole("", "", "", "y", "1", "nachweis.pdf", ""))).isEqualTo(Outcome.CREATED);
        }

        @Test
        void allInvoicesThatAreNotCancelledAreNamed() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.storedInvoice("302"));
            archive.put("/invoices/Rechnung 303.pdf", TestData.storedInvoice("303"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "n");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .contains("⚠ There are already invoices for Beispielkunde for 10/2026:\n"
                            + "  /invoices/Rechnung 302.pdf\n"
                            + "  /invoices/Rechnung 303.pdf\n"
                            + "Continue anyway? [y/N]: n");
        }

        @Test
        void aCancelledInvoiceIsOnlyANote() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.storedInvoice("302"));
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "302"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Billing period [10/2026]: \n"
                            + "ℹ Invoice 302 for 10/2026 was cancelled by 310.\n"
                            + "Hours: 1")
                    .doesNotContain("⚠");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void onlyTheInvoiceThatIsNotCancelledIsWarnedAbout() {
            archive.put("/invoices/Rechnung 302.pdf", TestData.storedInvoice("302"));
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "302"));
            archive.put("/invoices/Rechnung 311.pdf", TestData.storedInvoice("311"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "");

            assertThat(run(console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .contains("ℹ Invoice 302 for 10/2026 was cancelled by 310.\n"
                            + "⚠ There is already an invoice for Beispielkunde for 10/2026:\n"
                            + "  /invoices/Rechnung 311.pdf\n"
                            + "Continue anyway? [y/N]: ");
        }

        @Test
        void aFileThatCannotBeReadHasToBeConfirmed() {
            archive.putUnreadable("/invoices/fremd.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "", "y", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("⚠ Cannot read /invoices/fremd.pdf: the PDF contains no e-invoice XML\n"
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
        void unsuitableTimesheetIsRejectedAndAskedAgain() throws IOException {
            Files.writeString(workDir.resolve("cmyk.pdf"), "%PDF cmyk");
            pdfAValidator = pdf -> new String(pdf).contains("cmyk")
                    ? ValidationResult.invalid("not PDF/A-3b compliant", List.of("rule 6.2.4.3-4: DeviceCMYK"))
                    : ValidationResult.valid("PDF/A-3b compliant");
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "cmyk.pdf", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("✘ The timesheet cannot be used: not PDF/A-3b compliant")
                    .contains("  - rule 6.2.4.3-4: DeviceCMYK")
                    .contains("✔ Timesheet is suitable");
            assertThat(attachedTimesheets).singleElement().extracting(Timesheet::fileName).isEqualTo("nachweis.pdf");
        }
    }

    @Nested
    class Endings {

        @Test
        void declinedConfirmationGeneratesNothing() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "n");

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
        void failedGenerationShowsStepAndProblems() {
            eInvoiceResult = ValidationResult.invalid("invalid e-invoice", List.of("error: BR-CO-15 …"));
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .contains("✔ ⑧ XML embedded")
                    .contains("✘ Error in step ⑨ invalid e-invoice")
                    .contains("  - error: BR-CO-15 …")
                    .contains("No invoice was stored; the invoice number is still free.")
                    .doesNotContain("⑩");
            assertThat(generated).isEmpty();
        }
    }

    @Nested
    class ReferencesTest {

        @Test
        void areNotAskedIfNoneIsConfigured() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "");

            assertThat(run(console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("References").doesNotContain("Order number");
            assertThat(generated).singleElement().extracting(Invoice::references).isEqualTo(References.NONE);
        }

        @Test
        void configuredValuesAreTheDefaults() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "", "", "", "", "");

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
            assertThat(generated).singleElement().extracting(Invoice::references).isEqualTo(TestData.references());
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void canBeChangedOrLeftOut() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf",
                    "  Vertrag Nr. 7  ", "-", "", " - ", "");

            assertThat(run(console, TestData.references())).isEqualTo(Outcome.CREATED);
            assertThat(generated).singleElement().extracting(Invoice::references)
                    .isEqualTo(new References("Vertrag Nr. 7", null, "ABC-123", null));
            assertThat(console.transcript())
                    .contains("Contract                 Vertrag Nr. 7")
                    .doesNotContain("Order number             ")
                    .doesNotContain("Supplier number          ");
        }

        @Test
        void askIsAskedWithoutDefaultAndOnlyConfiguredOnesAreAsked() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "4500099999", "", "");

            References configured = new References(null, References.ASK, null, References.ASK);
            assertThat(run(console, configured)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("Order number: 4500099999")
                    .contains("Supplier number: ")
                    .doesNotContain("Contract")
                    .doesNotContain("Buyer reference")
                    .doesNotContain("<ask>");
            assertThat(generated).singleElement().extracting(Invoice::references)
                    .isEqualTo(new References(null, "4500099999", null, null));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void askItselfIsNotAValidAnswer() {
            ScriptedConsole console = new ScriptedConsole("", "", "", "1", "nachweis.pdf", "<ask>", "-", "");

            assertThat(run(console, new References(null, References.ASK, null, null))).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Please enter the reference, or - to leave it out.");
            assertThat(generated).singleElement().extracting(Invoice::references).isEqualTo(References.NONE);
        }
    }
}
