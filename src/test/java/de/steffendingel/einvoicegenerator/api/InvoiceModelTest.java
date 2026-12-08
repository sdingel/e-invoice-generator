package de.steffendingel.einvoicegenerator.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Checks, normalization, calculation rule and equality of the invoice model. */
class InvoiceModelTest {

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

        @ParameterizedTest
        @ValueSource(strings = {"max@example.com", "max.mustermann+rechnung@mail.example.co.uk", "m@e.de",
                "max@localhost.localdomain"})
        void acceptsPlausibleEmails(String email) {
            assertThat(sellerWithEmail(email).email()).isEqualTo(email);
        }

        @ParameterizedTest
        @ValueSource(strings = {"max.example.com", "@example.com", "max@", "max@example", "max@@example.com",
                "max@exa@mple.com", "max mustermann@example.com", "max@example .com", "max@.com", "max@example.",
                "max@example.com\n"})
        void rejectsImplausibleEmails(String email) {
            assertThatIllegalArgumentException().isThrownBy(() -> sellerWithEmail(email))
                    .withMessageStartingWith("email is not a plausible e-mail address");
        }

        @Test
        void requiresAnEmail() {
            assertThatIllegalArgumentException().isThrownBy(() -> sellerWithEmail(" "))
                    .withMessage("email must not be blank");
            assertThatNullPointerException().isThrownBy(() -> sellerWithEmail(null))
                    .withMessage("email must not be null");
        }

        private Seller sellerWithEmail(String email) {
            return new Seller("Max", TestData.sellerAddress(), "DE123456789", null, null, null, email, null);
        }

        private Seller seller(String iban) {
            return new Seller("Max", TestData.sellerAddress(), "DE123456789", null, iban, null, "m@example.com", null);
        }

        @Test
        void checksTheFormatOfTheBic() {
            assertThat(sellerWithBic("COBADEFFXXX").bic()).isEqualTo("COBADEFFXXX");
            assertThat(sellerWithBic("COBADEFF").bic()).isEqualTo("COBADEFF");
            assertThat(sellerWithBic("MARK DEF1 100").bic()).isEqualTo("MARKDEF1100");

            for (String invalid : List.of("cobadeffxxx", "COBADEF", "COBADEFFXX", "COBADEFFXXXX", "COB4DEFFXXX",
                    "COBAD3FFXXX", "COBA-DE-FF")) {
                assertThatIllegalArgumentException().as(invalid).isThrownBy(() -> sellerWithBic(invalid))
                        .withMessageContaining("bic must consist of 8 or 11 upper-case letters or digits");
            }
        }

        private Seller sellerWithBic(String bic) {
            return new Seller("Max", TestData.sellerAddress(), "DE123456789", null, "DE89370400440532013000", bic,
                    "m@example.com", null);
        }

        @Test
        void mayHaveNoBankDetailsButNoBicWithoutIban() {
            Seller seller = new Seller("Max", TestData.sellerAddress(), "DE123456789", null, " ", null, "m@example.com",
                    null);

            assertThat(seller.iban()).isNull();
            assertThat(TestData.seller().withoutBankDetails()).isEqualTo(new Seller("Max Mustermann",
                    TestData.sellerAddress(), "DE123456789", null, null, null, "max@example.com", "+49 000 0000000"));
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new Seller("Max", TestData.sellerAddress(), "DE123456789", null, null,
                            "COBADEFFXXX", "m@example.com", null))
                    .withMessage("a bic requires an iban");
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
    class PrecedingInvoiceTest {

        @Test
        void hasNumberAndDate() {
            assertThatIllegalArgumentException().isThrownBy(() -> new PrecedingInvoice(" ", LocalDate.of(2026, 10, 1)));
            assertThatNullPointerException().isThrownBy(() -> new PrecedingInvoice("301", null));
        }
    }

    @Nested
    class ReferencesTest {

        @Test
        void keepsValuesUntrimmedAndTreatsBlankAsMissing() {
            References references = new References(" Vertrag vom 15.01.2026 ", "", " ", null);

            assertThat(references).isEqualTo(new References(" Vertrag vom 15.01.2026 ", null, null, null));
            assertThat(new References("", " ", "\t", null)).isEqualTo(References.NONE);
        }
    }

    @Nested
    class BuyerTest {

        @Test
        void requiresNameAddressAndCustomerNumber() {
            Address address = TestData.buyer().address();

            assertThatIllegalArgumentException().isThrownBy(() -> new Buyer(" ", address, "K-1", null, null))
                    .withMessage("name must not be blank");
            assertThatNullPointerException().isThrownBy(() -> new Buyer("Beispiel GmbH", null, "K-1", null, null))
                    .withMessage("address must not be null");
            assertThatIllegalArgumentException().isThrownBy(() -> new Buyer("Beispiel GmbH", address, " ", null, null))
                    .withMessage("customerNumber must not be blank");
            assertThatNullPointerException().isThrownBy(() -> new Buyer("Beispiel GmbH", address, null, null, null))
                    .withMessage("customerNumber must not be null");
        }

        @Test
        void checksThePlausibilityOfTheEmail() {
            Address address = TestData.buyer().address();

            assertThat(new Buyer("Beispiel GmbH", address, "K-1", "a@b.de", null).email()).isEqualTo("a@b.de");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> new Buyer("Beispiel GmbH", address, "K-1", "buchhaltung.example.com", null))
                    .withMessageStartingWith("email is not a plausible e-mail address")
                    .withMessageEndingWith(": buchhaltung.example.com");
        }

        @Test
        void blankOptionalValuesAreNull() {
            Buyer buyer = new Buyer("Beispiel GmbH", TestData.buyer().address(), "K-1", " ", "");

            assertThat(buyer.email()).isNull();
            assertThat(buyer.contact()).isNull();
        }
    }

    @Nested
    class AttachmentTest {

        @Test
        void isImmutableAndComparedByContent() {
            byte[] content = {1, 2, 3};
            Attachment attachment = new Attachment("timesheet.pdf", "Tätigkeitsbericht 10/2026", content);
            content[0] = 9;
            attachment.content()[1] = 9;

            Attachment equal = new Attachment("timesheet.pdf", "Tätigkeitsbericht 10/2026", new byte[] {1, 2, 3});
            assertThat(attachment.content()).containsExactly(1, 2, 3);
            assertThat(attachment).isEqualTo(equal).hasSameHashCodeAs(equal);
            assertThat(attachment).isNotEqualTo(
                    new Attachment("timesheet.pdf", "Tätigkeitsbericht 10/2026", new byte[] {1, 2, 4}));
            assertThat(attachment.toString()).contains("3 bytes");
        }

        @Test
        void requiresFileNameDescriptionAndContent() {
            byte[] content = {1};

            assertThatIllegalArgumentException().isThrownBy(() -> new Attachment(" ", "Nachweis", content))
                    .withMessage("fileName must not be blank");
            assertThatIllegalArgumentException().isThrownBy(() -> new Attachment("t.pdf", " ", content))
                    .withMessage("description must not be blank");
            assertThatNullPointerException().isThrownBy(() -> new Attachment("t.pdf", null, content))
                    .withMessage("description must not be null");
            assertThatNullPointerException().isThrownBy(() -> new Attachment("t.pdf", "Nachweis", null))
                    .withMessage("content must not be null");
            assertThatIllegalArgumentException().isThrownBy(() -> new Attachment("t.pdf", "Nachweis", new byte[0]))
                    .withMessage("content must not be empty");
        }
    }

    @Nested
    class LineItemTest {

        @Test
        void normalizesQuantityAndUnitPriceToTwoDecimals() {
            LineItem item = TestData.item("37.5", "95");

            assertThat(item.quantity()).isEqualTo(new BigDecimal("37.50"));
            assertThat(item.unitPrice()).isEqualTo(new BigDecimal("95.00"));
            assertThat(TestData.item("37.500", "95.0")).isEqualTo(TestData.item("37.5", "95.00"));
            assertThat(TestData.item("1E+1", "1E+2").quantity()).isEqualTo(new BigDecimal("10.00"));
        }

        @ParameterizedTest
        @CsvSource({"19, 19", "19.00, 19", "7.50, 7.5", "2E+1, 20", "20, 20", "0.01, 0.01", "99.99, 99.99"})
        void removesTrailingZerosFromTheVatRate(BigDecimal vatRate, String expected) {
            assertThat(item(vatRate).vatRate()).isEqualTo(new BigDecimal(expected));
            assertThat(item(vatRate).vatRate().toString()).isEqualTo(expected);
        }

        @ParameterizedTest
        @CsvSource({
                "37.555, 95.00, quantity must have at most two decimals: 37.555",
                "37.5,   95.001, unitPrice must have at most two decimals: 95.001",
                "0,      95.00, quantity must not be 0",
                "0.00,   95.00, quantity must not be 0",
                "37.5,   0,     unitPrice must be positive: 0",
                "37.5,   -95.00, unitPrice must be positive: -95.00",
        })
        void rejectsInvalidQuantityAndUnitPrice(String quantity, String unitPrice, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> TestData.item(quantity, unitPrice))
                    .withMessage(message);
        }

        @Test
        void allowsANegativeQuantity() {
            assertThat(TestData.item("-37.5", "95.00").quantity()).isEqualTo(new BigDecimal("-37.50"));
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "0     | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): 0",
                "-7    | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): -7",
                "100   | vatRate must be greater than 0 and less than 100 (in percent, e.g. 19): 100",
                "7.555 | vatRate must have at most two decimals: 7.555",
        })
        void rejectsInvalidVatRates(BigDecimal vatRate, String message) {
            assertThatIllegalArgumentException().isThrownBy(() -> item(vatRate)).withMessage(message);
        }

        @Test
        void requiresTextAndUnit() {
            assertThatIllegalArgumentException().isThrownBy(() -> new LineItem(" ", BigDecimal.ONE, Unit.HOUR,
                    BigDecimal.ONE, BigDecimal.TEN)).withMessage("name must not be blank");
            assertThatNullPointerException().isThrownBy(() -> new LineItem("Beratung", BigDecimal.ONE, null,
                    BigDecimal.ONE, BigDecimal.TEN)).withMessage("unit must not be null");
        }

        private LineItem item(BigDecimal vatRate) {
            return new LineItem("Beratung", BigDecimal.ONE, Unit.HOUR, BigDecimal.ONE, vatRate);
        }
    }

    @Nested
    class TotalsTest {

        @Test
        void calculatesTheExampleFromTheProofOfConcept() {
            assertThat(Totals.calculate(TestData.item())).isEqualTo(new Totals(new BigDecimal("3562.50"),
                    new BigDecimal("676.88"), new BigDecimal("4239.38"))); // VAT 676.875 rounded half up
        }

        @ParameterizedTest(name = "{0} h × {1} € = {2} € net, {3} € VAT")
        @CsvSource({
                // quantity, price, net,  VAT
                "0.25,   95.00,  23.75,    4.51",     // VAT 4.5125
                "0.75,   95.82,  71.87,    13.66",    // net 71.865: half up, not half even (71.86)
                "1.5,    101.00, 151.50,   28.79",    // VAT 28.785: half up, not half even (28.78)
                "160,    120.00, 19200.00, 3648.00",
                "1,      0.01,   0.01,     0.00",     // VAT 0.0019 rounds to zero
                "0.25,   10.10,  2.53,     0.48",     // net 2.525 → 2.53
        })
        void roundsHalfUpToCents(String quantity, String unitPrice, String net, String vat) {
            Totals totals = Totals.calculate(TestData.item(quantity, unitPrice));

            assertThat(totals.netAmount()).isEqualTo(new BigDecimal(net));
            assertThat(totals.vatAmount()).isEqualTo(new BigDecimal(vat));
            assertThat(totals.grossAmount()).isEqualTo(new BigDecimal(net).add(new BigDecimal(vat)));
        }

        @ParameterizedTest(name = "{0} %: {1} € VAT")
        @CsvSource({
                // rate, VAT on 3562.50 net
                "7,    249.38",   // 249.375 rounded half up
                "7.5,  267.19",   // 267.1875
                "16,   570.00",
                "19.5, 694.69",   // 694.6875
        })
        void usesTheVatRate(BigDecimal vatRate, String vat) {
            Totals totals = Totals.calculate(new BigDecimal("37.5"), new BigDecimal("95.00"), vatRate);

            assertThat(totals.netAmount()).isEqualTo(new BigDecimal("3562.50"));
            assertThat(totals.vatAmount()).isEqualTo(new BigDecimal(vat));
        }

        @ParameterizedTest(name = "{0} h × {1}")
        @CsvSource({"0.25, 0.02", "0.5, 0.01", "1.25, 10.99", "37.75, 101.01", "0.01, 0.01", "0.75, 95.82"})
        void aNegatedQuantityGivesExactlyTheNegatedAmounts(String quantity, String unitPrice) {
            LineItem item = TestData.item(quantity, unitPrice);
            Totals original = Totals.calculate(item);
            Totals cancellation = Totals.calculate(TestData.negated(item));

            assertThat(cancellation).isEqualTo(new Totals(original.netAmount().negate(),
                    original.vatAmount().negate(), original.grossAmount().negate()));
        }

        @Test
        void amountsHaveTwoDecimalsSoThatEqualsIgnoresTheScale() {
            Totals totals = new Totals(new BigDecimal("100"), new BigDecimal("19.0"), new BigDecimal("119.000"));

            assertThat(totals.netAmount()).isEqualTo(new BigDecimal("100.00"));
            assertThat(totals.vatAmount()).isEqualTo(new BigDecimal("19.00"));
            assertThat(totals.grossAmount()).isEqualTo(new BigDecimal("119.00"));
            assertThat(totals).isEqualTo(new Totals(new BigDecimal("100.00"), new BigDecimal("19.00"),
                    new BigDecimal("119.00")));
        }

        @Test
        void rejectsMoreDecimalsAndAWrongGrossAmount() {
            assertThatIllegalArgumentException().isThrownBy(() -> new Totals(new BigDecimal("3562.505"),
                    new BigDecimal("676.88"), new BigDecimal("4239.38")))
                    .withMessage("netAmount must have at most two decimals: 3562.505");
            assertThatIllegalArgumentException().isThrownBy(() -> new Totals(new BigDecimal("3562.50"),
                    new BigDecimal("676.88"), new BigDecimal("4239.39")))
                    .withMessage("grossAmount must be netAmount + vatAmount = 4239.38, but is 4239.39");
            assertThatNullPointerException().isThrownBy(() -> new Totals(null, BigDecimal.ZERO, BigDecimal.ZERO))
                    .withMessage("netAmount must not be null");
        }
    }

    @Nested
    class InvoiceTest {

        @Test
        void acceptsTheExampleInvoice() {
            Invoice invoice = TestData.invoice();

            assertThat(invoice.isCancellation()).isFalse();
            assertThat(invoice.totals().grossAmount()).isEqualTo(new BigDecimal("4239.38"));
            assertThat(invoice.attachments()).containsExactly(TestData.attachment());
        }

        @Test
        void isEqualRegardlessOfTheScaleOfTheValuesAndCopiesOfTheAttachments() {
            Invoice invoice = TestData.invoice(TestData.item("37.50", "95"),
                    List.of(TestData.attachment()));

            assertThat(invoice).isEqualTo(TestData.invoice()).hasSameHashCodeAs(TestData.invoice());
        }

        @Test
        void requiresTheValues() {
            assertThatNullPointerException().isThrownBy(() -> with().type(null).build())
                    .withMessage("type must not be null");
            assertThatIllegalArgumentException().isThrownBy(() -> with().invoiceNumber(" ").build())
                    .withMessage("invoiceNumber must not be blank");
            assertThatNullPointerException().isThrownBy(() -> with().buyer(null).build())
                    .withMessage("buyer must not be null");
            assertThatNullPointerException().isThrownBy(() -> with().references(null).build())
                    .withMessage("references must not be null");
            assertThatNullPointerException().isThrownBy(() -> with().totals(null).build())
                    .withMessage("totals must not be null");
            assertThatIllegalArgumentException().isThrownBy(() -> with().paymentTerms(" ").build())
                    .withMessage("paymentTerms must not be blank");
            assertThatNullPointerException().isThrownBy(() -> with().attachments(null).build())
                    .withMessage("attachments must not be null");
        }

        @Test
        void hasAnUnmodifiableCopyOfTheAttachments() {
            List<Attachment> attachments = new ArrayList<>(List.of(TestData.attachment()));
            Invoice invoice = with().attachments(attachments).build();
            attachments.add(TestData.attachment("other.pdf"));

            assertThat(invoice.attachments()).hasSize(1);
            assertThatThrownBy(() -> invoice.attachments().clear()).isInstanceOf(UnsupportedOperationException.class);
            assertThatNullPointerException().isThrownBy(() -> with().attachments(Arrays.asList((Attachment) null))
                    .build());
        }

        @Test
        void mayHaveAnyNumberOfAttachmentsWithUniqueFileNames() {
            assertThat(with().attachments(List.of()).build().attachments()).isEmpty();
            assertThat(with().attachments(List.of(TestData.attachment("a.pdf"), TestData.attachment("b.pdf")))
                    .build().attachments()).hasSize(2);
            assertThatIllegalArgumentException().isThrownBy(() -> with().attachments(
                            List.of(TestData.attachment("a.pdf"), TestData.attachment("a.pdf"))).build())
                    .withMessage("the file names of the attachments must be unique: a.pdf");
        }

        @Test
        void hasAnOptionalPaymentReferenceOfAtMost140Characters() {
            assertThat(TestData.invoice().paymentReference()).isEqualTo("Rechnung 302 vom 02.11.2026");
            assertThat(with().paymentReference(null).build().paymentReference()).isNull();
            assertThat(with().paymentReference(" ").build().paymentReference()).isNull();
            // characters, not UTF-16 units: "𝄞" is one character in two units
            assertThat(with().paymentReference("𝄞".repeat(140)).build().paymentReference()).hasSize(280);
            assertThatIllegalArgumentException().isThrownBy(() -> with().paymentReference("x".repeat(141)).build())
                    .withMessageStartingWith("paymentReference must be at most 140 characters (SEPA remittance"
                            + " information), but has 141: xxx");
        }

        @ParameterizedTest
        @ValueSource(strings = {"dkk", "EURO", "ABC", "JPY", "KWD", "XAU"})
        void requiresAKnownCurrencyWithTwoDecimals(String currency) {
            assertThatIllegalArgumentException().isThrownBy(() -> with().currency(currency).build())
                    .withMessageStartingWith("currency ");
        }

        @Test
        void acceptsOtherCurrenciesWithTwoDecimals() {
            assertThat(with().currency("DKK").build().currency()).isEqualTo("DKK");
        }

        @Test
        void requiresADueDateThatIsNotBeforeTheInvoiceDate() {
            Invoice invoice = TestData.invoice();

            assertThatNullPointerException().isThrownBy(() -> with().dueDate(null).build())
                    .withMessage("dueDate must not be null");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().dueDate(invoice.invoiceDate().minusDays(1)).build())
                    .withMessage("dueDate must not be before invoiceDate: 2026-11-01 < 2026-11-02");
            assertThat(with().dueDate(invoice.invoiceDate()).build().dueDate()).isEqualTo(invoice.invoiceDate());
        }

        @Test
        void hasAPrecedingInvoiceAndANoteBothOrNeither() {
            PrecedingInvoice replaced = new PrecedingInvoice("301", LocalDate.of(2026, 10, 1));

            assertThatIllegalArgumentException().isThrownBy(() -> with().precedingInvoice(replaced).build())
                    .withMessage("an invoice has a precedingInvoice and a note both or neither");
            assertThatIllegalArgumentException().isThrownBy(() -> with().note("Diese Rechnung ersetzt ...").build())
                    .withMessage("an invoice has a precedingInvoice and a note both or neither");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().precedingInvoice(replaced).note(" ").build())
                    .withMessage("an invoice has a precedingInvoice and a note both or neither");
            assertThat(with().note(" ").build().note()).isNull();

            Invoice replacement = with().precedingInvoice(replaced).note("Diese Rechnung ersetzt ...").build();
            assertThat(replacement.precedingInvoice()).isEqualTo(replaced);
            assertThat(replacement.note()).isEqualTo("Diese Rechnung ersetzt ...");
        }

        @Test
        void isNotDatedBeforeTheCancelledInvoice() {
            LocalDate invoiceDate = TestData.invoice().invoiceDate();

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().precedingInvoice(new PrecedingInvoice("301", invoiceDate.plusDays(1)))
                            .note("Diese Rechnung ersetzt ...").build())
                    .withMessage("invoiceDate must not be before the date of the replaced invoice: 2026-11-02 < "
                            + "2026-11-03");
            assertThat(with().precedingInvoice(new PrecedingInvoice("301", invoiceDate))
                    .note("Diese Rechnung ersetzt ...")
                    .build().invoiceDate()).isEqualTo(invoiceDate);
        }

        @Test
        void requiresBankDetailsOfTheSeller() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().seller(TestData.seller().withoutBankDetails()).build())
                    .withMessage("the seller of an invoice must have an iban");
        }

        @Test
        void requiresAPositiveQuantity() {
            LineItem negative = TestData.negated(TestData.item());

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().item(negative).build())
                    .withMessage("quantity must be positive: -37.50");
        }

        @Test
        void requiresTheCalculatedTotals() {
            // 37.5 × 95.00 = 3562.50; 3562.50 × 19 % = 676.875 → 676.88 (half up)
            assertThatIllegalArgumentException().isThrownBy(() -> with().totals(totals("3562.49", "676.87")).build())
                    .withMessage("netAmount must be quantity × unitPrice = 3562.50, but is 3562.49");
            assertThatIllegalArgumentException().isThrownBy(() -> with().totals(totals("3562.50", "676.87")).build())
                    .withMessage("vatAmount must be netAmount × vatRate / 100 = 676.88, but is 676.87");
            assertThatIllegalArgumentException().isThrownBy(() -> with().totals(totals("3562.50", "676.89")).build())
                    .withMessage("vatAmount must be netAmount × vatRate / 100 = 676.88, but is 676.89");
        }

        private Totals totals(String net, String vat) {
            return new Totals(new BigDecimal(net), new BigDecimal(vat), new BigDecimal(net).add(new BigDecimal(vat)));
        }

        private InvoiceBuilder with() {
            return InvoiceBuilder.copyOf(TestData.invoice());
        }
    }

    @Nested
    class CancellationTest {

        @Test
        void acceptsTheExampleCancellation() {
            Invoice cancellation = TestData.cancellation();

            assertThat(cancellation.isCancellation()).isTrue();
            assertThat(cancellation.item().quantity()).isEqualTo(new BigDecimal("-37.50"));
            assertThat(cancellation.totals()).isEqualTo(new Totals(new BigDecimal("-3562.50"),
                    new BigDecimal("-676.88"), new BigDecimal("-4239.38")));
            assertThat(cancellation.totals().grossAmount().add(TestData.invoice().totals().grossAmount())).isZero();
        }

        @Test
        void requiresANegativeQuantity() {
            LineItem positive = TestData.item();

            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().item(positive).build())
                    .withMessage("quantity of a cancellation must be negative: 37.50");
        }

        @Test
        void hasNoDueDate() {
            assertThatIllegalArgumentException().isThrownBy(() -> with().dueDate(TestData.CANCELLATION_DATE).build())
                    .withMessage("a cancellation has no dueDate");
        }

        @Test
        void hasNoPaymentReference() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().paymentReference("Rechnung 310 vom 01.12.2026").build())
                    .withMessage("a cancellation has no paymentReference");
            assertThat(with().paymentReference(" ").build().paymentReference()).isNull();
        }

        @Test
        void requiresAPrecedingInvoiceThatIsNotLater() {
            assertThatNullPointerException().isThrownBy(() -> with().precedingInvoice(null).build())
                    .withMessage("precedingInvoice of a cancellation must not be null");
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().precedingInvoice(new PrecedingInvoice("302", LocalDate.of(2026, 12, 2)))
                            .build())
                    .withMessage("invoiceDate of a cancellation must not be before the date of the cancelled"
                            + " invoice: 2026-12-01 < 2026-12-02");
            assertThat(with().precedingInvoice(new PrecedingInvoice("302", TestData.CANCELLATION_DATE)).build()
                    .precedingInvoice().invoiceDate()).isEqualTo(TestData.CANCELLATION_DATE);
        }

        @Test
        void mayGiveAReasonThatIsNotTrimmed() {
            assertThat(with().note(" Falscher Stundensatz ").build().note())
                    .isEqualTo(" Falscher Stundensatz ");
            assertThat(with().note(" ").build().note()).isNull();
        }

        @Test
        void hasNoAttachments() {
            assertThatIllegalArgumentException()
                    .isThrownBy(() -> with().attachments(List.of(TestData.attachment())).build())
                    .withMessage("a cancellation has no attachments");
        }

        @Test
        void hasNoBankDetailsOfTheSeller() {
            assertThatIllegalArgumentException().isThrownBy(() -> with().seller(TestData.seller()).build())
                    .withMessage("the seller of a cancellation has no bank details");
        }

        @Test
        void requiresTheCalculatedTotals() {
            assertThatIllegalArgumentException().isThrownBy(() -> with().totals(TestData.invoice().totals()).build())
                    .withMessage("netAmount must be quantity × unitPrice = -3562.50, but is 3562.50");
        }

        private InvoiceBuilder with() {
            return InvoiceBuilder.copyOf(TestData.cancellation());
        }
    }
}
