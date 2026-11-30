package de.steffendingel.einvoicegenerator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.InvoiceFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class InvoiceCalculatorTest {

    private final InvoiceCalculator calculator = new InvoiceCalculator(TestData.seller());

    @Test
    void calculatesTheExampleFromTheProofOfConcept() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.number()).isEqualTo("302");
        assertThat(invoice.netAmount()).isEqualByComparingTo("3562.50");
        assertThat(invoice.vatRate()).isEqualByComparingTo("19");
        assertThat(invoice.vatAmount()).isEqualByComparingTo("676.88"); // 676.875 rounded half up
        assertThat(invoice.grossAmount()).isEqualByComparingTo("4239.38");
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
        InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), InvoiceFormat.defaults(),
                new PaymentNote(null), new CancellationNote(null), rate, Settings.DEFAULT_CURRENCY);

        Invoice invoice = configured.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.vatRate()).isEqualByComparingTo(rate);
        assertThat(invoice.netAmount()).isEqualByComparingTo("3562.50");
        assertThat(invoice.vatAmount()).isEqualByComparingTo(vat);
        assertThat(invoice.grossAmount()).isEqualByComparingTo(new BigDecimal("3562.50").add(new BigDecimal(vat)));
    }

    @Test
    void usesNineteenPercentByDefault() {
        assertThat(calculator.calculate(TestData.request("37.5"), "302").vatRate())
                .isEqualByComparingTo(Settings.DEFAULT_VAT_RATE)
                .isEqualByComparingTo("19");
    }

    @Test
    void usesEuroByDefault() {
        assertThat(calculator.calculate(TestData.request("37.5"), "302").currency())
                .isEqualTo(Settings.DEFAULT_CURRENCY)
                .isEqualTo("EUR");
    }

    @Test
    void usesTheConfiguredCurrency() {
        InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), InvoiceFormat.defaults(),
                new PaymentNote(null), new CancellationNote(null), Settings.DEFAULT_VAT_RATE, "DKK");

        Invoice invoice = configured.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.currency()).isEqualTo("DKK");
        assertThat(invoice.netAmount()).isEqualByComparingTo("3562.50"); // amounts do not depend on the currency
        assertThat(invoice.grossAmount()).isEqualByComparingTo("4239.38");
    }

    @Test
    void formatsThePaymentNote() {
        assertThat(calculator.calculate(TestData.request("37.5"), "302").paymentNote())
                .isEqualTo("Zahlbar bis 02.12.2026 ohne Abzug.");

        InvoiceFormat format = new InvoiceFormat("yyyy-MM-dd", null, null, null, null, null, null, null);
        InvoiceCalculator configured = new InvoiceCalculator(TestData.seller(), format,
                new PaymentNote("Due within {paymentTermDays} days ({dueDate})."), new CancellationNote(null), Settings.DEFAULT_VAT_RATE, Settings.DEFAULT_CURRENCY);
        assertThat(configured.calculate(TestData.request("37.5"), "302").paymentNote())
                .isEqualTo("Due within 30 days (2026-12-02).");
    }

    @Test
    void amountsHaveTwoDecimalPlaces() {
        Invoice invoice = calculator.calculate(TestData.request("37.5"), "302");

        assertThat(invoice.netAmount().scale()).isEqualTo(2);
        assertThat(invoice.vatAmount().scale()).isEqualTo(2);
        assertThat(invoice.grossAmount().scale()).isEqualTo(2);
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
        InvoiceRequest request = new InvoiceRequest(TestData.customer(new BigDecimal(rate), 30),
                BillingPeriod.of(YearMonth.of(2026, 10)), new BigDecimal(hours), LocalDate.of(2026, 11, 2), null);

        Invoice invoice = calculator.calculate(request, "1");

        assertThat(invoice.netAmount()).isEqualByComparingTo(net);
        assertThat(invoice.vatAmount()).isEqualByComparingTo(vat);
        assertThat(invoice.grossAmount()).isEqualByComparingTo(new BigDecimal(net).add(new BigDecimal(vat)));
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
        InvoiceRequest request = new InvoiceRequest(TestData.customer(new BigDecimal("95.00"), days),
                BillingPeriod.previousMonthOf(invoiceDate), BigDecimal.ONE, invoiceDate, null);

        assertThat(calculator.calculate(request, "1").dueDate()).isEqualTo(expectedDueDate);
    }

    @Test
    void takesOverRequestDataUnchanged() {
        InvoiceRequest request = TestData.request("37.5");

        Invoice invoice = calculator.calculate(request, "302");

        assertThat(invoice.invoiceDate()).isEqualTo(request.invoiceDate());
        assertThat(invoice.period()).isEqualTo(request.period());
        assertThat(invoice.customer()).isEqualTo(request.customer());
        assertThat(invoice.seller()).isEqualTo(TestData.seller());
        assertThat(invoice.hours()).isEqualByComparingTo("37.5");
        assertThat(invoice.hourlyRate()).isEqualByComparingTo("95.00");
        assertThat(invoice.references()).isEqualTo(TestData.references());
    }

    @Test
    void requiresSellerAndRequest() {
        assertThatNullPointerException().isThrownBy(() -> new InvoiceCalculator(null));
        assertThatNullPointerException().isThrownBy(() -> new InvoiceCalculator(TestData.seller(),
                InvoiceFormat.defaults(), new PaymentNote(null), new CancellationNote(null), null, Settings.DEFAULT_CURRENCY));
        assertThatNullPointerException().isThrownBy(() -> new InvoiceCalculator(TestData.seller(),
                InvoiceFormat.defaults(), new PaymentNote(null), new CancellationNote(null), Settings.DEFAULT_VAT_RATE, null));
        assertThatNullPointerException().isThrownBy(() -> calculator.calculate(null, "1"));
    }
}
