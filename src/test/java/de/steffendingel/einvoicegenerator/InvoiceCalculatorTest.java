package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceType;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Unit;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.format.TimesheetLabel;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InvoiceCalculatorTest {

    private final InvoiceCalculator calculator = new InvoiceCalculator(TestData.seller());

    private static InvoiceCalculator calculator(BigDecimal vatRate, String currency) {
        return new InvoiceCalculator(TestData.seller(), DisplayFormat.defaults(), new PaymentNote(null),
                new CancellationNote(null), new TimesheetLabel(null), vatRate, currency);
    }

    private static InvoiceRequest request(Customer customer, BillingPeriod period, String hours, LocalDate date) {
        return new InvoiceRequest(customer, period, new BigDecimal(hours), date, null, TestData.TIMESHEET_FILE_NAME,
                TestData.timesheet());
    }

    @Test
    void calculatesTheExampleFromTheProofOfConcept() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.type()).isEqualTo(InvoiceType.INVOICE);
        assertThat(invoice.invoiceNumber()).isEqualTo("302");
        assertThat(invoice.totals().netAmount()).isEqualByComparingTo("3562.50");
        assertThat(invoice.item().vatRate()).isEqualByComparingTo("19");
        assertThat(invoice.totals().vatAmount()).isEqualByComparingTo("676.88"); // 676.875 rounded half up
        assertThat(invoice.totals().grossAmount()).isEqualByComparingTo("4239.38");
    }

    @ParameterizedTest(name = "{0} %: {1} € VAT")
    @CsvSource({
            // rate, VAT on 3562.50 net
            "7,    249.38",   // 249.375 rounded half up
            "7.5,  267.19",   // 267.1875
            "16,   570.00",
            "19.5, 694.69",   // 694.6875
    })
    void usesTheConfiguredVatRate(BigDecimal rate, String vat) {
        Invoice invoice = calculator(rate, Settings.DEFAULT_CURRENCY).calculate(TestData.request("37.5"), "302");

        assertThat(invoice.item().vatRate()).isEqualByComparingTo(rate);
        assertThat(invoice.totals().netAmount()).isEqualByComparingTo("3562.50");
        assertThat(invoice.totals().vatAmount()).isEqualByComparingTo(vat);
        assertThat(invoice.totals().grossAmount())
                .isEqualByComparingTo(new BigDecimal("3562.50").add(new BigDecimal(vat)));
    }

    @Test
    void usesNineteenPercentAndEuroByDefault() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.item().vatRate()).isEqualByComparingTo(Settings.DEFAULT_VAT_RATE).isEqualByComparingTo("19");
        assertThat(invoice.currency()).isEqualTo(Settings.DEFAULT_CURRENCY).isEqualTo("EUR");
    }

    @Test
    void usesTheConfiguredCurrency() {
        Invoice invoice = calculator(Settings.DEFAULT_VAT_RATE, "DKK").calculate(TestData.request("37.5"), "302");

        assertThat(invoice.currency()).isEqualTo("DKK");
        assertThat(invoice.totals().netAmount()).isEqualByComparingTo("3562.50"); // amounts do not depend on it
        assertThat(invoice.totals().grossAmount()).isEqualByComparingTo("4239.38");
    }

    @Test
    void formatsThePaymentNoteAsPaymentTerms() {
        assertThat(calculator.calculate(TestData.request("37.5"), "302").paymentTerms())
                .isEqualTo("Zahlbar bis 02.12.2026 ohne Abzug.");

        DisplayFormat format = new DisplayFormat("yyyy-MM-dd", null, null, null, null, null, null, null);
        InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), format,
                new PaymentNote("Due within {paymentTermDays} days ({dueDate})."), new CancellationNote(null),
                new TimesheetLabel(null), Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY);
        assertThat(configured.calculate(TestData.request("37.5"), "302").paymentTerms())
                .isEqualTo("Due within 30 days (2026-12-02).");
    }

    @Test
    void theTimesheetIsTheOnlyAttachmentWithTheFormattedLabel() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.attachments()).containsExactly(new Attachment(TestData.TIMESHEET_FILE_NAME,
                "Tätigkeitsnachweis 10/2026", TestData.timesheet()));

        InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), DisplayFormat.defaults(),
                new PaymentNote(null), new CancellationNote(null), new TimesheetLabel("Stundennachweis {period}"),
                Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY);
        assertThat(configured.calculate(TestData.request("37.5"), "302").attachments())
                .singleElement().extracting(Attachment::description).isEqualTo("Stundennachweis 10/2026");
    }

    @Test
    void amountsHaveTwoDecimalPlaces() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.totals().netAmount().scale()).isEqualTo(2);
        assertThat(invoice.totals().vatAmount().scale()).isEqualTo(2);
        assertThat(invoice.totals().grossAmount().scale()).isEqualTo(2);
    }

    @ParameterizedTest(name = "{0} h × {1} € = {2} € net, {3} € VAT")
    @CsvSource({
            // hours, rate,  net,     VAT
            "0.25,   95.00,  23.75,   4.51",   // VAT 4.5125
            "0.75,   95.82,  71.87,   13.66",  // net 71.865: half up, not half even (71.86)
            "1.5,    101.00, 151.50,  28.79",  // VAT 28.785: half up, not half even (28.78)
            "160,    120.00, 19200.00, 3648.00",
            "1,      0.01,   0.01,    0.00",   // VAT 0.0019 rounds to zero
    })
    void roundsHalfUpToCents(String hours, String rate, String net, String vat) {
        Invoice invoice = calculator.calculate(request(TestData.customer(new BigDecimal(rate), 30),
                BillingPeriod.of(YearMonth.of(2026, 10)), hours, LocalDate.of(2026, 11, 2)), "1");

        assertThat(invoice.totals().netAmount()).isEqualByComparingTo(net);
        assertThat(invoice.totals().vatAmount()).isEqualByComparingTo(vat);
        assertThat(invoice.totals().grossAmount()).isEqualByComparingTo(new BigDecimal(net).add(new BigDecimal(vat)));
    }

    @ParameterizedTest(name = "{0} + {1} days = {2}")
    @CsvSource({
            "2026-11-02, 30, 2026-12-02",
            "2026-12-15, 30, 2027-01-14",  // year change
            "2028-02-15, 14, 2028-02-29",  // leap year
            "2026-11-02,  1, 2026-11-03",  // shortest payment term
            "2026-11-06, 15, 2026-11-21",  // Saturday: not moved to the next working day
    })
    void dueDateIsInvoiceDatePlusPaymentTerm(LocalDate invoiceDate, int days, LocalDate expectedDueDate) {
        InvoiceRequest request = request(TestData.customer(new BigDecimal("95.00"), days),
                BillingPeriod.previousMonthOf(invoiceDate), "1", invoiceDate);

        assertThat(calculator.calculate(request, "1").dueDate()).isEqualTo(expectedDueDate);
    }

    @Test
    void takesBuyerAndLineItemFromTheCustomer() {
        InvoiceRequest request = TestData.request("37.5");
        Customer customer = request.customer();

        Invoice invoice = calculator.calculate(request, "302");

        assertThat(invoice.invoiceDate()).isEqualTo(request.invoiceDate());
        assertThat(invoice.period()).isEqualTo(request.period());
        assertThat(invoice.buyer()).isEqualTo(new Buyer(customer.name(), customer.address(),
                customer.customerNumber(), customer.email(), customer.contact()));
        assertThat(invoice.seller()).isEqualTo(TestData.seller());
        assertThat(invoice.item()).isEqualTo(new LineItem(customer.itemName(), new BigDecimal("37.5"), Unit.HOUR,
                new BigDecimal("95.00"), new BigDecimal("19")));
        assertThat(invoice.references()).isEqualTo(TestData.invoiceReferences());
    }

    @Test
    void requiresSellerAndRequest() {
        assertThatNullPointerException().isThrownBy(() -> new InvoiceCalculator(null));
        assertThatNullPointerException().isThrownBy(() -> calculator(null, Settings.DEFAULT_CURRENCY));
        assertThatNullPointerException().isThrownBy(() -> calculator(Settings.DEFAULT_VAT_RATE, null));
        assertThatNullPointerException().isThrownBy(() -> calculator.calculate(null, "1"));
    }

    @Nested
    class Cancellation {

        private final Invoice original = TestData.invoice();

        @Test
        void negatesQuantityAndAmountsOfTheOriginal() {
            Invoice cancellation = calculator.calculateCancellation(original, TestData.customer(),
                    TestData.CANCELLATION_DATE, null, "310");

            assertThat(cancellation.type()).isEqualTo(InvoiceType.CANCELLATION);
            assertThat(cancellation.isCancellation()).isTrue();
            assertThat(cancellation.invoiceNumber()).isEqualTo("310");
            assertThat(cancellation.item().quantity()).isEqualByComparingTo("-37.5");
            assertThat(cancellation.item().unitPrice()).isEqualByComparingTo("95.00");
            assertThat(cancellation.totals().netAmount()).isEqualTo(new BigDecimal("-3562.50"));
            assertThat(cancellation.totals().vatAmount()).isEqualTo(new BigDecimal("-676.88"));
            assertThat(cancellation.totals().grossAmount()).isEqualTo(new BigDecimal("-4239.38"));
            assertThat(cancellation.totals().grossAmount().add(original.totals().grossAmount())).isZero();
        }

        @ParameterizedTest(name = "{0} h × {1}")
        @CsvSource({"0.25, 0.02", "0.5, 0.01", "1.25, 10.99", "37.75, 101.01", "0.01, 0.01"})
        void addsUpToZeroWithTheOriginalAlsoWhenRounding(String hours, String rate) {
            Invoice invoice = calculator.calculate(request(TestData.customer(new BigDecimal(rate), 30),
                    original.period(), hours, LocalDate.of(2026, 11, 2)), "302");

            Invoice cancellation = calculator.calculateCancellation(invoice, TestData.customer(),
                    TestData.CANCELLATION_DATE, null, "310");

            assertThat(cancellation.totals().netAmount()).isEqualTo(invoice.totals().netAmount().negate());
            assertThat(cancellation.totals().vatAmount()).isEqualTo(invoice.totals().vatAmount().negate());
            assertThat(cancellation.totals().grossAmount()).isEqualTo(invoice.totals().grossAmount().negate());
        }

        @Test
        void takesPeriodReferencesLineItemAndCurrencyFromTheOriginal() {
            Invoice inDkk = InvoiceBuilder.copyOf(original).period(BillingPeriod.of(YearMonth.of(2026, 9)))
                    .item(new LineItem("Altes Leistungsangebot", new BigDecimal("10"), Unit.HOUR,
                            new BigDecimal("100"), new BigDecimal("7")))
                    .currency("DKK").references(new References(null, "4711", null, null)).build();
            // configured differently since the original was created
            InvoiceCalculator configured = calculator(new BigDecimal("19"), "EUR");

            Invoice cancellation = configured.calculateCancellation(inDkk, TestData.customer(),
                    TestData.CANCELLATION_DATE, null, "310");

            assertThat(cancellation.period()).isEqualTo(BillingPeriod.of(YearMonth.of(2026, 9)));
            assertThat(cancellation.references()).isEqualTo(new References(null, "4711", null, null));
            assertThat(cancellation.item().name()).isEqualTo("Altes Leistungsangebot"); // not the customer's
            assertThat(cancellation.item().vatRate()).isEqualByComparingTo("7");
            assertThat(cancellation.item().unitPrice()).isEqualByComparingTo("100"); // not the customer's 95.00
            assertThat(cancellation.currency()).isEqualTo("DKK");
            assertThat(cancellation.totals().grossAmount()).isEqualTo(new BigDecimal("-1070.00"));
        }

        @Test
        void takesBuyerAndSellerWithoutBankDetailsFromTheConfiguration() {
            Customer customer = TestData.customer();

            Invoice cancellation = calculator.calculateCancellation(original, customer, TestData.CANCELLATION_DATE,
                    null, "310");

            assertThat(cancellation.buyer()).isEqualTo(new Buyer(customer.name(), customer.address(),
                    customer.customerNumber(), customer.email(), customer.contact()));
            assertThat(cancellation.seller()).isEqualTo(TestData.seller().withoutBankDetails());
            assertThat(cancellation.seller().iban()).isNull();
            assertThat(cancellation.attachments()).isEmpty();
        }

        @Test
        void refersToTheOriginalAndHasNoDueDate() {
            Invoice cancellation = calculator.calculateCancellation(original, TestData.customer(),
                    TestData.CANCELLATION_DATE, "  Falscher Stundensatz ", "310");

            assertThat(cancellation.invoiceDate()).isEqualTo(TestData.CANCELLATION_DATE);
            assertThat(cancellation.dueDate()).isNull();
            assertThat(cancellation.precedingInvoice()).isEqualTo(new PrecedingInvoice("302", LocalDate.of(2026, 11, 2)));
            assertThat(cancellation.cancellationReason()).isEqualTo("Falscher Stundensatz");
            assertThat(cancellation.paymentTerms()).isEqualTo("Wird mit der korrigierten Rechnung verrechnet.");
        }

        @Test
        void aBlankReasonIsNoReason() {
            assertThat(calculator.calculateCancellation(original, TestData.customer(), TestData.CANCELLATION_DATE,
                    " ", "310").cancellationReason()).isNull();
        }

        @Test
        void formatsTheConfiguredCancellationNote() {
            InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), DisplayFormat.defaults(),
                    new PaymentNote(null), new CancellationNote(
                            "Storno vom {invoiceDate} zu Rechnung {precedingInvoiceNumber} vom {precedingInvoiceDate}."),
                    new TimesheetLabel(null), Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY);

            assertThat(configured.calculateCancellation(original, TestData.customer(), TestData.CANCELLATION_DATE,
                    null, "310").paymentTerms())
                    .isEqualTo("Storno vom 01.12.2026 zu Rechnung 302 vom 02.11.2026.");
        }

        @Test
        void allowsTheDateOfTheOriginal() {
            assertThat(calculator.calculateCancellation(original, TestData.customer(), original.invoiceDate(), null,
                    "310").invoiceDate()).isEqualTo(original.invoiceDate());
        }

        @Test
        void rejectsADateBeforeTheOriginal() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> calculator.calculateCancellation(original, TestData.customer(),
                            LocalDate.of(2026, 11, 1), null, "310"))
                    .withMessage("the cancellation date 01.11.2026 must not be before the date of invoice 302"
                            + " (02.11.2026)");
        }

        @Test
        void rejectsTheCancellationOfACancellation() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> calculator.calculateCancellation(TestData.cancellation(),
                            TestData.customer(), TestData.CANCELLATION_DATE, null, "311"))
                    .withMessage("invoice 310 is itself a cancellation of invoice 302 and cannot be cancelled");
        }
    }
}
