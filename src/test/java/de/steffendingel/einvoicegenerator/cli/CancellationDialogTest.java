package de.steffendingel.einvoicegenerator.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.InvoiceService;
import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.cli.InteractiveDialog.Outcome;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.model.ValidationResult;
import de.steffendingel.einvoicegenerator.numbering.InvoiceNumberSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** The cancellation dialog with prepared answers and simple stand-ins for the steps. */
class CancellationDialogTest {

    private static final LocalDate TODAY = TestData.CANCELLATION_DATE;
    private static final String ORIGINAL = "/invoices/Rechnung 302.pdf";
    private static final Address OTHER_ADDRESS = new Address("Neue Straße 5", "54321", "Beispielstadt", "DE");

    private final StubArchive archive = new StubArchive();
    private final List<Integer> textChecks = new ArrayList<>();
    private long nextNumber = 310;
    private ValidationResult eInvoiceResult = ValidationResult.valid("valid e-invoice");
    private List<Customer> customers = List.of(TestData.customer(), muster(TestData.customer().address()));
    private boolean dryRun;

    @BeforeEach
    void storeTheOriginal() {
        archive.put(ORIGINAL, TestData.storedInvoice("302"));
    }

    private static Customer muster(Address address) {
        return new Customer("muster", "Muster AG", null, address, null, null, new BigDecimal("110"), 14,
                "Softwareentwicklung", null, null);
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
        DisplayFormat format = DisplayFormat.defaults();
        return new InvoiceService(numbers, new InvoiceCalculator(TestData.seller(), format, new PaymentNote(null),
                new CancellationNote(null), Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY),
                (invoice, labels) -> "<html/>", xhtml -> "PDF".getBytes(),
                (pdf, expected) -> {
                    textChecks.add(expected.size());
                    return ValidationResult.valid("text ok");
                }, format,
                (base, attachments) -> {
                    throw new AssertionError("a cancellation has no timesheets");
                },
                pdf -> ValidationResult.valid("PDF/A-3b compliant"), (invoice, timesheets) -> "<xml/>".getBytes(),
                (pdf, xml) -> pdf, eInvoice -> eInvoiceResult, archive, archive.reader());
    }

    private Outcome run(String number, ScriptedConsole console) {
        return new CancellationDialog(service(), customers, console, TODAY, DisplayFormat.defaults(), number, dryRun)
                .run();
    }

    /** The example invoice as read back, with another buyer. */
    private static StoredInvoice withBuyer(String name, Address address) {
        StoredInvoice i = TestData.storedInvoice();
        return new StoredInvoice(i.typeCode(), i.number(), i.invoiceDate(), i.period(), i.hours(), i.hourlyRate(),
                i.vatRate(), i.currency(), i.netAmount(), i.vatAmount(), i.grossAmount(), i.references(), name, address,
                null);
    }

    @Test
    void cancelsTheInvoiceGivenOnTheCommandLine() {
        ScriptedConsole console = new ScriptedConsole("", "Falscher Stundensatz", "");

        assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
        assertThat(archive.stored).singleElement().satisfies(cancellation -> {
            assertThat(cancellation.isCancellation()).isTrue();
            assertThat(cancellation.number()).isEqualTo("310");
            assertThat(cancellation.precedingInvoice().invoiceNumber()).isEqualTo("302");
            assertThat(cancellation.customer()).isEqualTo(TestData.customer());
            assertThat(cancellation.invoiceDate()).isEqualTo(TODAY);
            assertThat(cancellation.cancellationReason()).isEqualTo("Falscher Stundensatz");
            assertThat(cancellation.grossAmount()).isEqualByComparingTo("-4239.38");
        });
        assertThat(nextNumber).isEqualTo(311);
        assertThat(console.transcript())
                .startsWith(DialogSupport.LINE + "\n"
                        + "Invoice no. 302 of 02.11.2026 to Beispiel GmbH\n"
                        + "Billing period           01.10.2026 – 31.10.2026\n"
                        + "37,50 h × 95,00 €        =    3.562,50 €\n"
                        + "plus 19 % VAT            =      676,88 €\n"
                        + "Total                    =    4.239,38 €\n"
                        + DialogSupport.LINE + "\n"
                        + "Customer                 beispiel (Beispiel GmbH)\n"
                        + "Cancellation date [01.12.2026]: \n"
                        + "Reason (optional, - leaves it out): Falscher Stundensatz\n"
                        + DialogSupport.LINE + "\n"
                        + "Cancellation no. 310 to Beispiel GmbH\n"
                        + "Cancels invoice          302 of 02.11.2026\n"
                        + "Cancellation date        01.12.2026\n"
                        + "Billing period           01.10.2026 – 31.10.2026\n"
                        + "-37,50 h × 95,00 €       =   -3.562,50 €\n"
                        + "plus 19 % VAT            =     -676,88 €\n"
                        + "Total                    =   -4.239,38 €\n"
                        + "Payment note             Wird mit der korrigierten Rechnung verrechnet.\n"
                        + "Reason                   Falscher Stundensatz\n"
                        + "Contract                 Vertrag vom 15.01.2026\n")
                .contains("Create the cancellation? [Y/n]: \n✔ ① Invoice number checked")
                .contains("✔ ④ Text in the PDF checked\n✔ ⑥ PDF/A-3b checked")
                .contains("✔ ⑩ Cancellation stored\n✔ ⑪ Invoice number incremented")
                .doesNotContain("⑤")
                .endsWith("Cancellation created: /invoices/Stornorechnung 310.pdf\n"
                        + "Create the corrected invoice, if needed, with e-invoice-generator (without cancel), and"
                        + " send both to the customer.");
        assertThat(textChecks).containsExactly(3);
        assertThat(console.allAnswersUsed()).isTrue();
    }

    @Test
    void asksForTheNumberUntilAnInvoiceIsFound() {
        ScriptedConsole console = new ScriptedConsole("", "R302", "999", "302", "", "-", "");

        assertThat(run(null, console)).isEqualTo(Outcome.CREATED);
        assertThat(console.transcript())
                .contains("Number of the invoice to cancel: R302\n"
                        + "  Please enter the invoice number (digits only), e.g. 304.\n"
                        + "Number of the invoice to cancel: 999\n"
                        + "  No invoice with number 999 found in /invoices\n"
                        + "Number of the invoice to cancel: 302\n")
                .doesNotContain("Reason                   ");
        assertThat(archive.stored).singleElement().extracting(Invoice::cancellationReason).isNull();
        assertThat(console.allAnswersUsed()).isTrue();
    }

    @Test
    void anEmptyReasonLeavesItOut() {
        assertThat(run("302", new ScriptedConsole("", "", ""))).isEqualTo(Outcome.CREATED);
        assertThat(archive.stored).singleElement().extracting(Invoice::cancellationReason).isNull();
    }

    @Test
    void rejectsANumberThatIsNoNumber() {
        assertThatIllegalArgumentException().isThrownBy(() -> run("R302", new ScriptedConsole()));
    }

    @Nested
    class Stops {

        @Test
        void whenTheNumberFromTheCommandLineIsNotFound() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("999", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript()).isEqualTo("✘ Error: no invoice with number 999 found in /invoices");
        }

        @Test
        void whenTheInvoiceIsItselfACancellation() {
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "302"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("310", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .contains("Cancellation no. 310 of 01.12.2026 to Beispiel GmbH")
                    .contains("-37,50 h × 95,00 €")
                    .endsWith("✘ Invoice 310 is itself a cancellation of invoice 302 and cannot be cancelled.");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void whenTheInvoiceIsItselfACancellationAlsoInADryRun() {
            dryRun = true;
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "302"));

            assertThat(run("310", new ScriptedConsole())).isEqualTo(Outcome.FAILED);
        }

        @Test
        void whenTheInvoiceWasAlreadyCancelled() {
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "302"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .endsWith(DialogSupport.LINE + "\n"
                            + "✘ Invoice 302 was already cancelled by 310: /invoices/Stornorechnung 310.pdf");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void notWhenAnotherInvoiceWasCancelled() {
            archive.put("/invoices/Rechnung 303.pdf", TestData.storedInvoice("303"));
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.storedCancellation("310", "303"));
            nextNumber = 311;

            assertThat(run("302", new ScriptedConsole("", "", ""))).isEqualTo(Outcome.CREATED);
        }
    }

    @Nested
    class UnreadableFiles {

        @BeforeEach
        void storeAnUnreadableFile() {
            archive.putUnreadable("/invoices/fremd.pdf");
        }

        @Test
        void abortByDefault() {
            ScriptedConsole console = new ScriptedConsole("");

            assertThat(run("302", console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .endsWith("⚠ Cannot read /invoices/fremd.pdf: the PDF contains no e-invoice XML\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Aborted, no cancellation was created.");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void canBeIgnored() {
            ScriptedConsole console = new ScriptedConsole("y", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void areOnlyAWarningInADryRun() {
            dryRun = true;
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ Cannot read /invoices/fremd.pdf")
                    .doesNotContain("Continue anyway?");
            assertThat(console.allAnswersUsed()).isTrue();
        }
    }

    @Nested
    class CustomerOfTheOriginal {

        @Test
        void isFoundByTheTrimmedName() {
            archive.put(ORIGINAL, withBuyer(" Muster AG ", TestData.customer().address()));

            assertThat(run("302", new ScriptedConsole("", "", ""))).isEqualTo(Outcome.CREATED);
            assertThat(archive.stored).singleElement().extracting(invoice -> invoice.customer().id())
                    .isEqualTo("muster");
        }

        @Test
        void isChosenIfNoCustomerHasTheName() {
            archive.put(ORIGINAL, withBuyer("Alte Firma GmbH", TestData.customer().address()));
            ScriptedConsole console = new ScriptedConsole("", "3", "muster", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("ℹ No customer in customers.yaml has the name of the buyer of invoice 302:\n"
                            + "  Alte Firma GmbH\n"
                            + "  Beispielweg 2, 54321 Beispielstadt, DE\n"
                            + "Customer:\n"
                            + "  1) beispiel     Beispiel GmbH\n"
                            + "  2) muster       Muster AG\n"
                            + "Choice: \n"
                            + "  Please enter a number from 1 to 2 or a customer ID.\n"
                            + "Choice: 3\n"
                            + "  Please enter a number from 1 to 2 or a customer ID.\n"
                            + "Choice: muster\n"
                            + "Cancellation date");
            assertThat(archive.stored).singleElement().extracting(invoice -> invoice.customer().id())
                    .isEqualTo("muster");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void isChosenIfMoreThanOneCustomerHasTheName() {
            Customer second = new Customer("beispiel-zwei", "Beispiel GmbH", null, TestData.customer().address(), null,
                    null, new BigDecimal("100"), 14, "Beratung", null, null);
            customers = List.of(TestData.customer(), second);
            ScriptedConsole console = new ScriptedConsole("2", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript())
                    .contains("ℹ More than one customer in customers.yaml has the name of the buyer of invoice 302:");
            assertThat(archive.stored).singleElement().extracting(invoice -> invoice.customer().id())
                    .isEqualTo("beispiel-zwei");
        }

        @Test
        void withAnotherAddressAbortsByDefault() {
            archive.put(ORIGINAL, withBuyer("Beispiel GmbH", OTHER_ADDRESS));
            ScriptedConsole console = new ScriptedConsole("");

            assertThat(run("302", console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .endsWith("Customer                 beispiel (Beispiel GmbH)\n"
                            + "⚠ The address of beispiel in customers.yaml differs from invoice 302; the cancellation"
                            + " gets the address from customers.yaml.\n"
                            + "  Invoice 302            Neue Straße 5, 54321 Beispielstadt, DE\n"
                            + "  customers.yaml         Beispielweg 2, 54321 Beispielstadt, DE\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Aborted, no cancellation was created.");
        }

        @Test
        void withAnotherAddressCanBeConfirmedAndGetsTheConfiguredAddress() {
            archive.put(ORIGINAL, withBuyer("Beispiel GmbH", OTHER_ADDRESS));

            assertThat(run("302", new ScriptedConsole("y", "", "", ""))).isEqualTo(Outcome.CREATED);
            assertThat(archive.stored).singleElement().extracting(invoice -> invoice.customer().address())
                    .isEqualTo(TestData.customer().address());
        }

        @Test
        void chosenWithAnotherAddressIsChosenAgainWhenDeclined() {
            customers = List.of(TestData.customer(), muster(OTHER_ADDRESS));
            archive.put(ORIGINAL, withBuyer("Alte Firma GmbH", TestData.customer().address()));
            ScriptedConsole console = new ScriptedConsole("2", "n", "1", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The address of muster in customers.yaml differs");
            assertThat(archive.stored).singleElement().extracting(invoice -> invoice.customer().id())
                    .isEqualTo("beispiel");
            assertThat(console.allAnswersUsed()).isTrue();
        }
    }

    @Nested
    class CancellationDate {

        @Test
        void beforeTheOriginalIsAskedAgain() {
            ScriptedConsole console = new ScriptedConsole("1.11.2026", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Cancellation date [01.12.2026]: 1.11.2026\n"
                    + "  The cancellation date must not be before the date of invoice 302 (02.11.2026).\n"
                    + "Cancellation date [01.12.2026]: \n");
            assertThat(archive.stored).singleElement().extracting(Invoice::invoiceDate).isEqualTo(TODAY);
        }

        @Test
        void otherThanTodayHasToBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("2.11.2026", "n", "30.11.2026", "y", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The cancellation date 02.11.2026 is not today (01.12.2026).");
            assertThat(archive.stored).singleElement().extracting(Invoice::invoiceDate)
                    .isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(console.allAnswersUsed()).isTrue();
        }
    }

    @Nested
    class DryRun {

        @BeforeEach
        void enableDryRun() {
            dryRun = true;
        }

        @Test
        void createsADryRunWithoutUsingUpTheNumber() {
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(archive.stored).isEmpty();
            assertThat(archive.dryRuns).singleElement().extracting(Invoice::number).isEqualTo("310");
            assertThat(nextNumber).isEqualTo(310);
            assertThat(console.transcript())
                    .startsWith("Dry run: the cancellation is stored with the suffix -dry-run, the invoice counter is"
                            + " not changed.")
                    .contains("Create the cancellation (dry run)? [Y/n]: ")
                    .contains("✔ ⑩ Cancellation stored\n– ⑪ Invoice number not incremented (dry run)")
                    .endsWith("Dry run created: /invoices/Stornorechnung 310-dry-run.pdf\n"
                            + "The invoice counter was not changed; the next invoice or cancellation gets number 310"
                            + " again.");
        }

        @Test
        void anEarlierCancellationIsOnlyANote() {
            archive.put("/invoices/Stornorechnung 305.pdf", TestData.storedCancellation("305", "302"));
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("ℹ Invoice 302 was already cancelled by 305:"
                    + " /invoices/Stornorechnung 305.pdf (continuing, as this is a dry run)");
            assertThat(archive.dryRuns).hasSize(1);
        }
    }

    @Nested
    class Endings {

        @Test
        void declinedConfirmationCreatesNothing() {
            assertThat(run("302", new ScriptedConsole("", "", "n"))).isEqualTo(Outcome.ABORTED);
            assertThat(archive.stored).isEmpty();
            assertThat(nextNumber).isEqualTo(310);
        }

        @Test
        void abortWithCtrlCOrCtrlD() {
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run(null, console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript()).endsWith("Aborted, no cancellation was created.");
        }

        @Test
        void failedGenerationShowsStepAndProblems() {
            eInvoiceResult = ValidationResult.invalid("invalid e-invoice", List.of("error: BR-CO-15 …"));
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .contains("✘ Error in step ⑨ invalid e-invoice")
                    .contains("  - error: BR-CO-15 …")
                    .endsWith("No cancellation was stored; the invoice number is still free.");
            assertThat(archive.stored).isEmpty();
        }
    }
}
