package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks the argument validation and normalization in the constructors of the model records. */
class RecordValidationTest {

    @Nested
    class CustomerTest {

        @Test
        void requiresACustomerNumber() {
            assertThat(customerWithNumber("K-1").customerNumber()).isEqualTo("K-1");
            assertThatIllegalArgumentException().isThrownBy(() -> customerWithNumber(" "))
                    .withMessageContaining("customerNumber");
            assertThatNullPointerException().isThrownBy(() -> customerWithNumber(null))
                    .withMessageContaining("customerNumber");
        }

        @Test
        void contactAndEmailAreOptional() {
            Customer c = TestData.customer();
            Customer customer = new Customer(c.id(), c.name(), null, c.address(), c.customerNumber(), " ", "",
                    c.hourlyRate(), c.paymentTermDays(), c.itemName(), null, null);

            assertThat(customer.contact()).isNull();
            assertThat(customer.email()).isNull();
            assertThat(customer.shortName()).isEqualTo(c.name());
            assertThat(customer.references()).isEqualTo(ConfiguredReferences.NONE);
        }

        @Test
        void checksThePlausibilityOfTheEmail() {
            Customer c = TestData.customer();

            assertThatIllegalArgumentException().isThrownBy(() -> new Customer(c.id(), c.name(), null, c.address(),
                            c.customerNumber(), null, "buchhaltung@example", c.hourlyRate(), c.paymentTermDays(),
                            c.itemName(), null, null))
                    .withMessageStartingWith("email is not a plausible e-mail address");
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
            return new Customer(id, c.name(), c.shortName(), c.address(), c.customerNumber(), c.contact(), c.email(),
                    c.hourlyRate(), c.paymentTermDays(), c.itemName(), c.references(), c.timesheet());
        }

        private Customer customerWithNumber(String customerNumber) {
            Customer c = TestData.customer();
            return new Customer(c.id(), c.name(), c.shortName(), c.address(), customerNumber, c.contact(), c.email(),
                    c.hourlyRate(), c.paymentTermDays(), c.itemName(), c.references(), c.timesheet());
        }
    }

    @Nested
    class ReferencesTest {

        @Test
        void treatsBlankAsMissing() {
            ConfiguredReferences references = new ConfiguredReferences("Vertrag vom 15.01.2026", "", " ", null);

            assertThat(references).isEqualTo(new ConfiguredReferences("Vertrag vom 15.01.2026", null, null, null));
            assertThat(new ConfiguredReferences("", " ", "\t", null)).isEqualTo(ConfiguredReferences.NONE);
        }

        @Test
        void detectsUnansweredAsk() {
            assertThat(new ConfiguredReferences(null, "<ask>", null, null).containsAsk()).isTrue();
            assertThat(new ConfiguredReferences(null, null, null, "<ask>").containsAsk()).isTrue();
            assertThat(TestData.references().containsAsk()).isFalse();
            assertThat(ConfiguredReferences.NONE.containsAsk()).isFalse();
        }

        @Test
        void customerNeverHasNullReferencesAndMayAsk() {
            ConfiguredReferences ask = new ConfiguredReferences(null, ConfiguredReferences.ASK, null, null);

            assertThat(TestData.customerWithReferences(null).references()).isEqualTo(ConfiguredReferences.NONE);
            assertThat(TestData.customerWithReferences(ask).references()).isEqualTo(ask);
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

        @Test
        void neverHasNullReferences() {
            InvoiceRequest r = TestData.request("37.5");

            assertThat(new InvoiceRequest(r.customer(), r.period(), r.hours(), r.invoiceDate(), null,
                    r.timesheetFileName(), r.timesheet()).references())
                    .isEqualTo(References.NONE);
        }

        @Test
        void copiesTheTimesheetAndComparesItsContent() {
            InvoiceRequest r = TestData.request("37.5");
            byte[] content = {'%', 'P', 'D', 'F'};
            InvoiceRequest request = new InvoiceRequest(r.customer(), r.period(), r.hours(), r.invoiceDate(),
                    r.references(), "t.pdf", content);
            content[0] = 'x';
            request.timesheet()[1] = 'x';

            assertThat(request.timesheet()).containsExactly('%', 'P', 'D', 'F');
            InvoiceRequest same = new InvoiceRequest(r.customer(), r.period(), r.hours(), r.invoiceDate(),
                    r.references(), "t.pdf", new byte[] {'%', 'P', 'D', 'F'});
            assertThat(request).isEqualTo(same).hasSameHashCodeAs(same);
            assertThat(request.toString()).contains("timesheet=4 bytes");
        }

        @Test
        void comparesTheCancelledInvoice() {
            InvoiceRequest r = TestData.request("37.5");
            CancelledInvoice replaced = new CancelledInvoice(new PrecedingInvoice("301", LocalDate.of(2026, 11, 3)),
                    new PrecedingInvoice("303", LocalDate.of(2026, 11, 10)));
            InvoiceRequest replacement = new InvoiceRequest(r.customer(), r.period(), r.hours(), r.invoiceDate(),
                    r.references(), r.timesheetFileName(), r.timesheet(), replaced);

            assertThat(r.replaced()).isNull();
            assertThat(replacement).isNotEqualTo(r).isEqualTo(new InvoiceRequest(r.customer(), r.period(), r.hours(),
                    r.invoiceDate(), r.references(), r.timesheetFileName(), r.timesheet(), replaced));
            assertThat(replacement.toString()).contains("replaced=CancelledInvoice[");
        }

        @Test
        void requiresATimesheet() {
            InvoiceRequest r = TestData.request("37.5");

            assertThatIllegalArgumentException().isThrownBy(() -> new InvoiceRequest(r.customer(), r.period(),
                    r.hours(), r.invoiceDate(), r.references(), "t.pdf", new byte[0]));
            assertThatIllegalArgumentException().isThrownBy(() -> new InvoiceRequest(r.customer(), r.period(),
                    r.hours(), r.invoiceDate(), r.references(), " ", r.timesheet()));
        }
    }

    @Nested
    class CancelledInvoiceTest {

        @Test
        void theCancellationIsNotDatedBeforeTheInvoice() {
            PrecedingInvoice invoice = new PrecedingInvoice("301", LocalDate.of(2026, 11, 3));

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new CancelledInvoice(invoice,
                            new PrecedingInvoice("303", LocalDate.of(2026, 11, 2))))
                    .withMessage("the cancellation must not be dated before the invoice: 2026-11-02 < 2026-11-03");
            assertThat(new CancelledInvoice(invoice, new PrecedingInvoice("303", LocalDate.of(2026, 11, 3)))
                    .cancellation().invoiceNumber()).isEqualTo("303");
            assertThatNullPointerException().isThrownBy(() -> new CancelledInvoice(null, invoice));
            assertThatNullPointerException().isThrownBy(() -> new CancelledInvoice(invoice, null));
        }
    }

    @Nested
    class PreparedInvoiceTest {

        @Test
        void theBuyerMustBeTheCustomer() {
            Customer c = TestData.customer();
            Customer other = new Customer(c.id(), c.name(), c.shortName(), c.address(), "K-9999", c.contact(),
                    c.email(), c.hourlyRate(), c.paymentTermDays(), c.itemName(), c.references(), c.timesheet());

            assertThat(TestData.prepared().customer()).isEqualTo(c);
            assertThatIllegalArgumentException().isThrownBy(() -> new PreparedInvoice(other, TestData.invoice()))
                    .withMessageContaining("K-4711").withMessageContaining("K-9999");
        }
    }
}
