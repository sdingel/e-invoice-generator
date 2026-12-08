package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.business.CancellationNote;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.InvoiceFactory;
import de.steffendingel.einvoicegenerator.business.InvoiceNumberSource;
import de.steffendingel.einvoicegenerator.business.InvoiceService;
import de.steffendingel.einvoicegenerator.business.PaymentNote;
import de.steffendingel.einvoicegenerator.business.PaymentReference;
import de.steffendingel.einvoicegenerator.business.ReplacementNote;
import de.steffendingel.einvoicegenerator.business.TestData;
import de.steffendingel.einvoicegenerator.business.TimesheetLabel;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** The cancellation dialog with prepared answers and simple stand-ins for the number source, codec and archive. */
class CancellationDialogTest {

    private static final LocalDate TODAY = TestData.CANCELLATION_DATE;
    private static final String ORIGINAL = "/invoices/Rechnung 302.pdf";
    private static final Address OTHER_ADDRESS = new Address("Neue Straße 5", "54321", "Beispielstadt", "DE");

    private final StubArchive archive = new StubArchive();
    private long nextNumber = 310;
    private List<Customer> customers = List.of(TestData.customer(), muster(TestData.customer().address()));
    private boolean dryRun;

    @BeforeEach
    void storeTheOriginal() {
        archive.put(ORIGINAL, TestData.invoice("302"));
    }

    private static Customer muster(Address address) {
        return new Customer("muster", "Muster AG", null, address, "10027", null, null, new BigDecimal("110"), 14,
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
        return new InvoiceService(numbers, new InvoiceFactory(TestData.seller(), format, new PaymentNote(null),
                new PaymentReference(null), new CancellationNote(null), new ReplacementNote(null),
                new TimesheetLabel(null), InvoiceFactory.DEFAULT_VAT_RATE, InvoiceFactory.DEFAULT_CURRENCY),
                archive.codec(), archive);
    }

    private Outcome run(String number, ScriptedConsole console) {
        return new CancellationDialog(service(), customers, console, TODAY, DisplayFormat.defaults(), number, dryRun)
                .run();
    }

    /** The example invoice as read back, with another buyer. */
    private static Invoice withBuyer(String name, String customerNumber, Address address) {
        Invoice invoice = TestData.invoice();
        Buyer buyer = invoice.buyer();
        return InvoiceBuilder.copyOf(invoice)
                .buyer(new Buyer(name, address, customerNumber, buyer.email(), buyer.contact())).build();
    }

    @Test
    void cancelsTheInvoiceGivenOnTheCommandLine() {
        ScriptedConsole console = new ScriptedConsole("", "Falscher Stundensatz", "");

        assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
        assertThat(archive.stored).singleElement().satisfies(prepared -> {
            assertThat(prepared.customer()).isEqualTo(TestData.customer());
            Invoice cancellation = prepared.invoice();
            assertThat(cancellation.isCancellation()).isTrue();
            assertThat(cancellation.invoiceNumber()).isEqualTo("310");
            assertThat(cancellation.precedingInvoice().invoiceNumber()).isEqualTo("302");
            assertThat(cancellation.invoiceDate()).isEqualTo(TODAY);
            assertThat(cancellation.note()).isEqualTo("Falscher Stundensatz");
            assertThat(cancellation.totals().grossAmount()).isEqualByComparingTo("-4239.38");
            assertThat(cancellation.attachments()).isEmpty();
        });
        assertThat(archive.written).containsExactly(archive.stored.get(0).invoice());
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
                .endsWith("Create the cancellation? [Y/n]: \n"
                        + "Creating the cancellation …\n"
                        + "\n"
                        + "Cancellation created: /invoices/Stornorechnung 310.pdf\n"
                        + "Create the corrected invoice, if needed, with e-invoice-generator (without cancel): it"
                        + " asks whether the new invoice replaces invoice 302. Send both to the customer.");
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
        assertThat(archive.stored).singleElement().extracting(prepared -> prepared.invoice().note()).isNull();
        assertThat(console.allAnswersUsed()).isTrue();
    }

    @Test
    void anEmptyReasonLeavesItOut() {
        assertThat(run("302", new ScriptedConsole("", "", ""))).isEqualTo(Outcome.CREATED);
        assertThat(archive.stored).singleElement().extracting(prepared -> prepared.invoice().note()).isNull();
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
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.cancellation("310", "302"));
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
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.cancellation("310", "302"));

            assertThat(run("310", new ScriptedConsole())).isEqualTo(Outcome.FAILED);
        }

        @Test
        void whenTheInvoiceWasAlreadyCancelled() {
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.cancellation("310", "302"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .endsWith(DialogSupport.LINE + "\n"
                            + "✘ Invoice 302 was already cancelled by 310: /invoices/Stornorechnung 310.pdf");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void notWhenAnotherInvoiceWasCancelled() {
            archive.put("/invoices/Rechnung 303.pdf", TestData.invoice("303"));
            archive.put("/invoices/Stornorechnung 310.pdf", TestData.cancellation("310", "303"));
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
                    .endsWith("⚠ Cannot read /invoices/fremd.pdf: the PDF contains no embedded factur-x.xml\n"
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
        void haveToBeConfirmedInADryRunToo() {
            dryRun = true;
            ScriptedConsole console = new ScriptedConsole("");

            assertThat(run("302", console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript()).contains("⚠ Cannot read /invoices/fremd.pdf: ")
                    .endsWith("Continue anyway? [y/N]: \n"
                            + "Aborted, no cancellation was created.");
            assertThat(archive.dryRuns).isEmpty();
        }
    }

    @Nested
    class CustomerOfTheOriginal {

        @Test
        void isFoundByTheCustomerNumber() {
            archive.put(ORIGINAL, withBuyer("Muster AG", "10027", TestData.customer().address()));
            // the contact and e-mail of the example buyer differ from those of muster
            ScriptedConsole console = new ScriptedConsole("y", "", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Customer                 muster (Muster AG)\n");
            assertThat(archive.stored).singleElement().extracting(prepared -> prepared.customer().id())
                    .isEqualTo("muster");
        }

        @Test
        void isNotFoundByTheName() {
            archive.put(ORIGINAL, withBuyer("Beispiel GmbH", "K-0815", TestData.customer().address()));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript()).endsWith("✘ No customer in customers.yaml has the customer number K-0815"
                    + " of the buyer of invoice 302 (Beispiel GmbH). Was the customer number changed? It identifies the"
                    + " customer and must not be changed once it was used on an invoice.");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void withoutDifferencesIsNotAskedAbout() {
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).doesNotContain("differs").doesNotContain("Continue anyway?");
        }

        @Test
        void withDifferencesAbortsByDefault() {
            Invoice original = InvoiceBuilder.copyOf(withBuyer("Beispiel AG", "K-4711", OTHER_ADDRESS))
                    .seller(otherSeller()).build();
            archive.put(ORIGINAL, original);
            ScriptedConsole console = new ScriptedConsole("");

            assertThat(run("302", console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript())
                    .endsWith("Customer                 beispiel (Beispiel GmbH)\n"
                            + "⚠ The configuration differs from invoice 302; the cancellation gets buyer and seller"
                            + " from the configuration:\n"
                            + "  Buyer name:\n"
                            + "    Invoice 302          Beispiel AG\n"
                            + "    Configuration        Beispiel GmbH\n"
                            + "  Buyer address:\n"
                            + "    Invoice 302          Neue Straße 5, 54321 Beispielstadt, DE\n"
                            + "    Configuration        Beispielweg 2, 54321 Beispielstadt, DE\n"
                            + "  Seller name:\n"
                            + "    Invoice 302          Max Mustermann IT\n"
                            + "    Configuration        Max Mustermann\n"
                            + "  Seller VAT ID:\n"
                            + "    Invoice 302          DE999999999\n"
                            + "    Configuration        DE123456789\n"
                            + "  Seller tax number:\n"
                            + "    Invoice 302          123/456/78901\n"
                            + "    Configuration        (none)\n"
                            + "  Seller e-mail:\n"
                            + "    Invoice 302          it@example.com\n"
                            + "    Configuration        max@example.com\n"
                            + "  Seller phone:\n"
                            + "    Invoice 302          (none)\n"
                            + "    Configuration        +49 000 0000000\n"
                            + "Continue anyway? [y/N]: \n"
                            + "Aborted, no cancellation was created.");
            assertThat(archive.stored).isEmpty();
        }

        @Test
        void showsAMissingContactOrEMailAsNone() {
            Invoice original = TestData.invoice();
            Buyer buyer = original.buyer();
            archive.put(ORIGINAL, InvoiceBuilder.copyOf(original).buyer(new Buyer(buyer.name(), buyer.address(),
                    buyer.customerNumber(), null, "Hans Muster")).build());
            ScriptedConsole console = new ScriptedConsole("n");

            assertThat(run("302", console)).isEqualTo(Outcome.ABORTED);
            assertThat(console.transcript()).contains("  Buyer contact:\n"
                    + "    Invoice 302          Hans Muster\n"
                    + "    Configuration        Erika Musterfrau\n"
                    + "  Buyer e-mail:\n"
                    + "    Invoice 302          (none)\n"
                    + "    Configuration        buchhaltung@example.com\n");
        }

        @Test
        void withConfirmedDifferencesGetsBuyerAndSellerFromTheConfiguration() {
            archive.put(ORIGINAL, InvoiceBuilder.copyOf(withBuyer("Beispiel AG", "K-4711", OTHER_ADDRESS))
                    .seller(otherSeller()).build());

            assertThat(run("302", new ScriptedConsole("y", "", "", ""))).isEqualTo(Outcome.CREATED);
            assertThat(archive.stored).singleElement().satisfies(prepared -> {
                assertThat(prepared.invoice().buyer().name()).isEqualTo("Beispiel GmbH");
                assertThat(prepared.invoice().buyer().address()).isEqualTo(TestData.customer().address());
                assertThat(prepared.invoice().seller()).isEqualTo(TestData.seller().withoutBankDetails());
            });
        }

        /**
         * The example seller with another name, VAT ID, tax number, e-mail and without phone, as on an older invoice.
         */
        private Seller otherSeller() {
            Seller seller = TestData.seller();
            return new Seller("Max Mustermann IT", seller.address(), "DE999999999", "123/456/78901", seller.iban(),
                    seller.bic(), "it@example.com", null);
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
            assertThat(archive.stored).singleElement().extracting(prepared -> prepared.invoice().invoiceDate()).isEqualTo(TODAY);
        }

        @Test
        void otherThanTodayHasToBeConfirmed() {
            ScriptedConsole console = new ScriptedConsole("2.11.2026", "n", "30.11.2026", "y", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("⚠ The cancellation date 02.11.2026 is not today (01.12.2026).");
            assertThat(archive.stored).singleElement().extracting(prepared -> prepared.invoice().invoiceDate())
                    .isEqualTo(LocalDate.of(2026, 11, 30));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void beforeTheInvoiceWithThePreviousNumberHasToBeConfirmedWithTheOtherWarnings() {
            archive.put("/invoices/Rechnung 309.pdf", InvoiceBuilder.copyOf(TestData.invoice("309"))
                    .invoiceDate(LocalDate.of(2026, 11, 28)).dueDate(LocalDate.of(2026, 12, 28)).build());
            ScriptedConsole console = new ScriptedConsole("27.11.2026", "", "28.11.2026", "y", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Cancellation date [01.12.2026]: 27.11.2026\n"
                    + "⚠ The cancellation date 27.11.2026 is not today (01.12.2026).\n"
                    + "⚠ The cancellation date 27.11.2026 is before the date of invoice 309 (28.11.2026), which has"
                    + " the previous number.\n"
                    + "Continue anyway? [y/N]: \n"
                    + "Cancellation date [01.12.2026]: 28.11.2026\n"
                    + "⚠ The cancellation date 28.11.2026 is not today (01.12.2026).\n"
                    + "Continue anyway? [y/N]: y\n");
            assertThat(archive.stored).singleElement().extracting(prepared -> prepared.invoice().invoiceDate())
                    .isEqualTo(LocalDate.of(2026, 11, 28));
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void isCheckedAgainstACancellationWithThePreviousNumber() {
            archive.put("/invoices/Stornorechnung 309.pdf", InvoiceBuilder.copyOf(TestData.cancellation("309", "301"))
                    .invoiceDate(LocalDate.of(2026, 12, 2)).build());
            ScriptedConsole console = new ScriptedConsole("", "y", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains("Cancellation date [01.12.2026]: \n"
                    + "⚠ The cancellation date 01.12.2026 is before the date of cancellation 309 (02.12.2026), which has"
                    + " the previous number.\n"
                    + "Continue anyway? [y/N]: y\n");
            assertThat(console.allAnswersUsed()).isTrue();
        }

        @Test
        void isNotCheckedAgainstAPreviousInvoiceThatCannotBeRead() {
            archive.unreadableByNumber.put("309", "/invoices/fremd.pdf");
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.CREATED);
            assertThat(console.transcript()).contains(DialogSupport.LINE + "\n"
                    + "Customer                 beispiel (Beispiel GmbH)\n"
                    + "⚠ The dates are not checked against invoice 309 (the previous number): cannot read"
                    + " /invoices/fremd.pdf: the PDF contains no embedded factur-x.xml\n"
                    + "Cancellation date [01.12.2026]: \n"
                    + "Reason");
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
            assertThat(archive.dryRuns).singleElement().extracting(prepared -> prepared.invoice().invoiceNumber())
                    .isEqualTo("ENTWURF-310");
            assertThat(nextNumber).isEqualTo(310);
            assertThat(console.transcript())
                    .startsWith("Dry run: the cancellation number gets the prefix \"ENTWURF-\", the cancellation is"
                            + " stored with the suffix -dry-run, the invoice counter is not changed.")
                    .contains("Cancellation no. ENTWURF-310 to Beispiel GmbH")
                    .contains("Create the cancellation (dry run)? [Y/n]: ")
                    .endsWith("Creating the cancellation …\n"
                            + "\n"
                            + "Dry run created: /invoices/Stornorechnung ENTWURF-310-dry-run.pdf\n"
                            + "The invoice counter was not changed; the next invoice or cancellation gets number 310"
                            + " again.");
        }

        /** A dry run shows what a real run would do now. */
        @Test
        void anEarlierCancellationStopsItLikeARealRun() {
            archive.put("/invoices/Stornorechnung 305.pdf", TestData.cancellation("305", "302"));
            ScriptedConsole console = new ScriptedConsole();

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript()).endsWith("✘ Invoice 302 was already cancelled by 305:"
                    + " /invoices/Stornorechnung 305.pdf");
            assertThat(archive.dryRuns).isEmpty();
        }

        @Test
        void refusesANumberThatIsAlreadyUsedLikeARealRun() {
            archive.put("/invoices/Rechnung 310.pdf", TestData.invoice("310"));
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript()).contains("invoice number 310 is already used: /invoices/Rechnung 310.pdf");
            assertThat(archive.dryRuns).isEmpty();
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
        void failedGenerationShowsTheFindings() {
            archive.findings = "error: BR-CO-15 …\nmissing text in the PDF: \"302\"";
            ScriptedConsole console = new ScriptedConsole("", "", "");

            assertThat(run("302", console)).isEqualTo(Outcome.FAILED);
            assertThat(console.transcript())
                    .endsWith("Creating the cancellation …\n"
                            + "✘ The cancellation cannot be created:\n"
                            + "  - error: BR-CO-15 …\n"
                            + "  - missing text in the PDF: \"302\"\n"
                            + "No cancellation was stored; the invoice number is still free.");
            assertThat(archive.stored).isEmpty();
            assertThat(nextNumber).isEqualTo(310);
        }
    }
}
