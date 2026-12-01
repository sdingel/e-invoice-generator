package de.steffendingel.einvoicegenerator.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks the argument validation and normalization in the constructors of the model records. */
class RecordValidationTest {

    @Nested
    class AddressTest {

        @Test
        void keepsZipAsTextWithLeadingZero() {
            assertThat(new Address("Straße 1", "01067", "Dresden", "DE").zip()).isEqualTo("01067");
        }

        @Test
        void requiresTwoLetterUpperCaseCountryCode() {
            assertThatIllegalArgumentException().isThrownBy(() -> new Address("Straße 1", "12345", "Ort", "de"));
            assertThatIllegalArgumentException().isThrownBy(() -> new Address("Straße 1", "12345", "Ort", "DEU"));
        }

        @Test
        void rejectsBlankFields() {
            assertThatIllegalArgumentException().isThrownBy(() -> new Address(" ", "12345", "Ort", "DE"));
            assertThatNullPointerException().isThrownBy(() -> new Address("Straße 1", null, "Ort", "DE"));
        }
    }

    @Nested
    class SellerTest {

        @Test
        void requiresVatIdOrTaxNumber() {
            Address address = TestData.sellerAddress();

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new Seller("Max", address, null, " ", "DE89370400440532013000", null, "m@example.com", null))
                    .withMessageContaining("vatId or taxNumber");
            assertThat(new Seller("Max", address, null, "123/456/78901", "DE89370400440532013000", null, "m@example.com", null)
                    .taxNumber()).isEqualTo("123/456/78901");
        }

        @Test
        void checksFormatAndCheckDigitsOfTheIban() {
            assertThat(seller("AT61 1904 3002 3457 3201").iban()).isEqualTo("AT611904300234573201");
            assertThat(seller("GB29NWBK60161331926819").iban()).isEqualTo("GB29NWBK60161331926819");

            assertThatIllegalArgumentException().isThrownBy(() -> seller("DE88370400440532013000"))
                    .withMessageContaining("iban has wrong check digits: DE88370400440532013000");
            assertThatIllegalArgumentException().isThrownBy(() -> seller("DE89370400440532013001"))
                    .withMessageContaining("wrong check digits");
            assertThatIllegalArgumentException().isThrownBy(() -> seller("de89370400440532013000"))
                    .withMessageContaining("country code");
            assertThatIllegalArgumentException().isThrownBy(() -> seller("DE89-3704-0044-0532-0130-00"))
                    .withMessageContaining("country code");
            assertThatIllegalArgumentException().isThrownBy(() -> seller("DE8937040044"))   // too short
                    .withMessageContaining("country code");
            assertThatIllegalArgumentException().isThrownBy(() -> seller("DE89" + "1".repeat(31))) // 35 characters
                    .withMessageContaining("country code");
        }

        private Seller seller(String iban) {
            return new Seller("Max", TestData.sellerAddress(), "DE123456789", null, iban, null, "m@example.com", null);
        }

        @Test
        void normalizesIbanAndBlankOptionalValues() {
            Seller seller = new Seller("Max", TestData.sellerAddress(), "DE123456789", "",
                    "DE89 3704 0044 0532 0130 00", " ", "m@example.com", " ");

            assertThat(seller.iban()).isEqualTo("DE89370400440532013000");
            assertThat(seller.taxNumber()).isNull();
            assertThat(seller.bic()).isNull();
            assertThat(seller.phone()).isNull();
        }
    }

    @Nested
    class CustomerTest {

        @Test
        void fieldsAreNeverNullAndCannotBeChangedFromOutside() {
            Map<String, String> fields = new HashMap<>(Map.of("vertragsdatum", "15.01.2026"));
            Customer customer = customerWithFields(fields);
            fields.put("ansprechpartner", "z. Hd. Erika Musterfrau");

            assertThat(customer.fields()).containsOnlyKeys("vertragsdatum");
            assertThatThrownBy(() -> customer.fields().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
            assertThat(customerWithFields(null).fields()).isEmpty();
        }

        @Test
        void rejectsInvalidRateAndPaymentTerm() {
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.customer(BigDecimal.ZERO, 30));
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.customer(new BigDecimal("95.005"), 30))
                    .withMessageContaining("hourlyRate must have at most two decimals: 95.005");
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.customer(new BigDecimal("95"), 0))
                    .withMessageContaining("paymentTermDays must be at least 1");
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.customer(new BigDecimal("95"), -1));
        }

        @Test
        void acceptsRatesWithAtMostTwoDecimals() {
            assertThat(TestData.customer(new BigDecimal("95.50"), 1).hourlyRate()).isEqualByComparingTo("95.5");
            assertThat(TestData.customer(new BigDecimal("95.000"), 1).hourlyRate()).isEqualByComparingTo("95");
            assertThat(TestData.customer(new BigDecimal("1E+2"), 1).hourlyRate()).isEqualByComparingTo("100");
        }

        @ParameterizedTest
        @ValueSource(strings = {"beispiel", "muster-ag", "kunde2", "2-kunde", "müller", "straße"})
        void acceptsIdsWithLowercaseLettersDigitsAndHyphens(String id) {
            assertThat(customerWithId(id).id()).isEqualTo(id);
        }

        @ParameterizedTest
        @ValueSource(strings = {"Beispiel", "MUSTER", "muster ag", "muster_ag", "2", "12-3", "-", "kunde.2"})
        void rejectsOtherIds(String id) {
            assertThatIllegalArgumentException().isThrownBy(() -> customerWithId(id))
                    .withMessageContaining("id must consist of lowercase letters, digits and hyphens")
                    .withMessageEndingWith(": " + id);
        }

        private Customer customerWithId(String id) {
            Customer c = TestData.customer();
            return new Customer(id, c.name(), c.shortName(), c.address(), c.vatId(), c.email(), c.hourlyRate(),
                    c.paymentTermDays(), c.itemText(), c.references(), c.fields());
        }

        private Customer customerWithFields(Map<String, String> fields) {
            Customer c = TestData.customer();
            return new Customer(c.id(), c.name(), c.shortName(), c.address(), c.vatId(), c.email(), c.hourlyRate(),
                    c.paymentTermDays(), c.itemText(), c.references(), fields);
        }
    }

    @Nested
    class ReferencesTest {

        @Test
        void trimsValuesAndTreatsBlankAsMissing() {
            References references = new References("  Vertrag vom 15.01.2026 ", "", " ", null);

            assertThat(references).isEqualTo(new References("Vertrag vom 15.01.2026", null, null, null));
            assertThat(new References("", " ", "\t", null)).isEqualTo(References.NONE);
        }

        @Test
        void detectsUnansweredAsk() {
            assertThat(new References(null, " <ask> ", null, null).containsAsk()).isTrue();
            assertThat(new References(null, null, null, "<ask>").containsAsk()).isTrue();
            assertThat(TestData.references().containsAsk()).isFalse();
            assertThat(References.NONE.containsAsk()).isFalse();
        }

        @Test
        void customerAndInvoiceNeverHaveNullReferences() {
            assertThat(TestData.customerWithReferences(null).references()).isEqualTo(References.NONE);
            assertThat(TestData.invoice((References) null).references()).isEqualTo(References.NONE);
        }

        @Test
        void customerMayAskButInvoiceRequestMustNot() {
            References ask = new References(null, References.ASK, null, null);
            Customer customer = TestData.customerWithReferences(ask);

            assertThat(customer.references()).isEqualTo(ask);
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.invoice(customer, ask))
                    .withMessageContaining("references must not contain <ask>");
        }
    }

    @Nested
    class InvoiceRequestTest {

        @Test
        void requiresPositiveHours() {
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.request("0"));
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.request("-1"));
        }

        @Test
        void allowsAtMostTwoDecimals() {
            assertThat(TestData.request("37.25").hours()).isEqualByComparingTo("37.25");
            assertThat(TestData.request("37.250").hours()).isEqualByComparingTo("37.25");
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.request("37.555"))
                    .withMessageContaining("hours must have at most two decimals: 37.555");
        }
    }

    @Nested
    class InvoiceTest {

        @Test
        void rejectsInconsistentAmountsAndDates() {
            LocalDate date = LocalDate.of(2026, 11, 2);
            BillingPeriod period = BillingPeriod.of(YearMonth.of(2026, 10));

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> invoice(date, date, period, "100.00", "19.00", "119.01"))
                    .withMessageContaining("grossAmount");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> invoice(date, date.minusDays(1), period, "100.00", "19.00", "119.00"))
                    .withMessageContaining("dueDate");
        }

        @Test
        void anInvoiceHasNoPrecedingInvoiceAndNoCancellationReason() {
            Invoice i = TestData.invoice();

            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(i.type(), i.number(), i.invoiceDate(),
                            i.dueDate(), i.period(), i.seller(), i.customer(), i.references(), i.paymentNote(), i.hours(),
                            i.hourlyRate(), i.netAmount(), i.vatRate(), i.vatAmount(), i.grossAmount(), i.currency(),
                            new PrecedingInvoice("301", i.invoiceDate()), null))
                    .withMessage("only a cancellation has a precedingInvoice");
            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(i.type(), i.number(), i.invoiceDate(),
                            i.dueDate(), i.period(), i.seller(), i.customer(), i.references(), i.paymentNote(), i.hours(),
                            i.hourlyRate(), i.netAmount(), i.vatRate(), i.vatAmount(), i.grossAmount(), i.currency(),
                            null, "Grund"))
                    .withMessage("only a cancellation has a cancellationReason");
        }

        @Test
        void aCancellationHasNegativeHoursAndAmountsButAPositiveRate() {
            Invoice c = TestData.cancellation();

            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            null, c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(),
                            c.hours().negate(), c.hourlyRate(), c.netAmount(), c.vatRate(), c.vatAmount(),
                            c.grossAmount(), c.currency(), c.precedingInvoice(), null))
                    .withMessageContaining("hours of a cancellation must be negative");
            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            null, c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(), c.hours(),
                            c.hourlyRate(), c.netAmount().negate(), c.vatRate(), c.vatAmount().negate(),
                            c.grossAmount().negate(), c.currency(), c.precedingInvoice(), null))
                    .withMessageContaining("netAmount of a cancellation must not be positive");
            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            null, c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(), c.hours(),
                            c.hourlyRate().negate(), c.netAmount(), c.vatRate(), c.vatAmount(), c.grossAmount(),
                            c.currency(), c.precedingInvoice(), null))
                    .withMessageContaining("hourlyRate must be positive");
        }

        @Test
        void aCancellationHasNoDueDateButAPrecedingInvoiceThatIsNotLater() {
            Invoice c = TestData.cancellation();

            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            c.invoiceDate(), c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(),
                            c.hours(), c.hourlyRate(), c.netAmount(), c.vatRate(), c.vatAmount(), c.grossAmount(),
                            c.currency(), c.precedingInvoice(), null))
                    .withMessage("a cancellation has no dueDate");
            assertThatNullPointerException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            null, c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(), c.hours(),
                            c.hourlyRate(), c.netAmount(), c.vatRate(), c.vatAmount(), c.grossAmount(), c.currency(),
                            null, null))
                    .withMessageContaining("precedingInvoice");
            assertThatIllegalArgumentException().isThrownBy(() -> new Invoice(c.type(), c.number(), c.invoiceDate(),
                            null, c.period(), c.seller(), c.customer(), c.references(), c.paymentNote(), c.hours(),
                            c.hourlyRate(), c.netAmount(), c.vatRate(), c.vatAmount(), c.grossAmount(), c.currency(),
                            new PrecedingInvoice("302", c.invoiceDate().plusDays(1)), null))
                    .withMessageContaining("must not be before the date of the cancelled invoice");
        }

        private Invoice invoice(LocalDate invoiceDate, LocalDate dueDate, BillingPeriod period,
                                String net, String vat, String gross) {
            return new Invoice(InvoiceType.INVOICE, "1", invoiceDate, dueDate, period, TestData.seller(),
                    TestData.customer(), References.NONE, "Zahlbar sofort.", BigDecimal.ONE, new BigDecimal("100.00"),
                    new BigDecimal(net), new BigDecimal("19"), new BigDecimal(vat), new BigDecimal(gross), "EUR", null,
                    null);
        }
    }

    @Nested
    class StoredInvoiceTest {

        @Test
        void acceptsTheExampleInvoice() {
            StoredInvoice invoice = TestData.storedInvoice();

            assertThat(invoice.grossAmount()).isEqualByComparingTo("4239.38");
            assertThat(invoice.precedingInvoice()).isNull();
        }

        @Test
        void requiresTheCalculationRulesOfTheTool() {
            // 37.5 × 95.00 = 3562.50; 3562.50 × 19 % = 676.875 → 676.88 (half up)
            assertThat(stored("37.5", "95.00", "3562.50", "676.88", "4239.38").netAmount()).isEqualByComparingTo("3562.50");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> stored("37.5", "95.00", "3562.49", "676.87", "4239.36"))
                    .withMessage("netAmount must be hours × hourlyRate = 3562.50, but is 3562.49");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> stored("37.5", "95.00", "3562.50", "676.87", "4239.37"))
                    .withMessage("vatAmount must be netAmount × vatRate / 100 = 676.88, but is 676.87");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> stored("37.5", "95.00", "3562.50", "676.88", "4239.39"))
                    .withMessage("grossAmount must be netAmount + vatAmount = 4239.38, but is 4239.39");
        }

        @Test
        void roundsHalfUpLikeTheCalculator() {
            // 0.25 × 10.10 = 2.525 → 2.53
            assertThat(stored("0.25", "10.10", "2.53", "0.48", "3.01").netAmount()).isEqualByComparingTo("2.53");
            assertThatIllegalArgumentException().isThrownBy(() -> stored("0.25", "10.10", "2.52", "0.48", "3.00"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"3562.5", "3562.500"})
        void requiresAmountsWithExactlyTwoDecimals(String net) {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> stored("37.5", "95.00", net, "676.88", "4239.38"))
                    .withMessage("netAmount must have exactly two decimals: " + net);
        }

        @Test
        void defaultsToNoReferences() {
            StoredInvoice i = TestData.storedInvoice();
            StoredInvoice withoutReferences = new StoredInvoice(i.typeCode(), i.number(), i.invoiceDate(), i.period(),
                    i.hours(), i.hourlyRate(), i.vatRate(), i.currency(), i.netAmount(), i.vatAmount(), i.grossAmount(),
                    null, i.buyerName(), i.buyerAddress(), new PrecedingInvoice("301", LocalDate.of(2026, 10, 1)));

            assertThat(withoutReferences.references()).isEqualTo(References.NONE);
            assertThat(withoutReferences.precedingInvoice().number()).isEqualTo("301");
        }

        @Test
        void aPrecedingInvoiceHasNumberAndDate() {
            assertThatIllegalArgumentException().isThrownBy(() -> new PrecedingInvoice(" ", LocalDate.of(2026, 10, 1)));
            assertThatNullPointerException().isThrownBy(() -> new PrecedingInvoice("301", null));
        }

        private StoredInvoice stored(String hours, String hourlyRate, String net, String vat, String gross) {
            StoredInvoice i = TestData.storedInvoice();
            return new StoredInvoice(i.typeCode(), i.number(), i.invoiceDate(), i.period(), new BigDecimal(hours),
                    new BigDecimal(hourlyRate), new BigDecimal("19"), i.currency(), new BigDecimal(net),
                    new BigDecimal(vat), new BigDecimal(gross), i.references(), i.buyerName(), i.buyerAddress(), null);
        }
    }

    @Nested
    class TimesheetTest {

        @Test
        void isImmutableAndComparedByContent() {
            byte[] content = {1, 2, 3};
            Timesheet timesheet = new Timesheet("timesheet.pdf", "Stundennachweis 10/2026", content);
            content[0] = 9;
            timesheet.pdf()[1] = 9;

            assertThat(timesheet.pdf()).containsExactly(1, 2, 3);
            assertThat(timesheet).isEqualTo(new Timesheet("timesheet.pdf", "Stundennachweis 10/2026", new byte[] {1, 2, 3}));
            assertThat(timesheet).hasSameHashCodeAs(new Timesheet("timesheet.pdf", "Stundennachweis 10/2026", new byte[] {1, 2, 3}));
            assertThat(timesheet.toString()).contains("3 bytes");
        }

        @Test
        void rejectsEmptyPdf() {
            assertThatIllegalArgumentException().isThrownBy(() -> new Timesheet("t.pdf", "Nachweis", new byte[0]));
        }
    }

    @Nested
    class ValidationResultTest {

        @Test
        void validResultHasNoProblems() {
            assertThat(ValidationResult.valid("PDF/A-3b compliant").problems()).isEmpty();
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new ValidationResult(true, "ok", List.of("problem")));
        }

        @Test
        void invalidResultKeepsProblems() {
            ValidationResult result = ValidationResult.invalid("not PDF/A", List.of("6.2.4.3-2: DeviceRGB"));

            assertThat(result.valid()).isFalse();
            assertThat(result.problems()).containsExactly("6.2.4.3-2: DeviceRGB");
        }
    }
}
