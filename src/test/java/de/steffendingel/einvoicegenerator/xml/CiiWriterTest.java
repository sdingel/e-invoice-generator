package de.steffendingel.einvoicegenerator.xml;

import static de.steffendingel.einvoicegenerator.xml.CiiXPath.AGREEMENT;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.BUYER;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.DELIVERY;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.DOCUMENT;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.LINE;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.ROOT;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.SELLER;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.SETTLEMENT;
import static de.steffendingel.einvoicegenerator.xml.CiiXPath.SUMMATION;
import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.TimeZone;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Checks the written XML with XPath against the CII syntax binding of EN 16931. The round trip proves only that
 * writer and reader are symmetric; these checks find a mistake that both make in the same way, e.g. a value in the
 * wrong element.
 */
class CiiWriterTest {

    private static final String LINE_TAX = LINE + "/ram:SpecifiedLineTradeSettlement/ram:ApplicableTradeTax";
    private static final String TAX = SETTLEMENT + "/ram:ApplicableTradeTax";
    private static final String CONTACT = SELLER + "/ram:DefinedTradeContact";
    private static final String PAYMENT_MEANS = SETTLEMENT + "/ram:SpecifiedTradeSettlementPaymentMeans";
    private static final String PAYMENT_TERMS = SETTLEMENT + "/ram:SpecifiedTradePaymentTerms";
    private static final String ATTACHMENT = AGREEMENT + "/ram:AdditionalReferencedDocument";

    private static CiiXPath invoice;

    @BeforeAll
    static void writeTheExampleInvoice() throws Exception {
        invoice = xml(TestData.invoice());
    }

    /** Every business term of the example invoice at its place. */
    static Stream<Arguments> businessTerms() {
        return Stream.of(
                Arguments.of("BT-24", ROOT + "/rsm:ExchangedDocumentContext/ram:GuidelineSpecifiedDocumentContextParameter"
                        + "/ram:ID", "urn:cen.eu:en16931:2017"),
                Arguments.of("BT-1", DOCUMENT + "/ram:ID", "302"),
                Arguments.of("BT-3", DOCUMENT + "/ram:TypeCode", "380"),
                Arguments.of("BT-2", DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString", "20261102"),
                Arguments.of("BT-2 format", DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString/@format", "102"),
                Arguments.of("BT-5", SETTLEMENT + "/ram:InvoiceCurrencyCode", "EUR"),
                Arguments.of("BT-9", PAYMENT_TERMS + "/ram:DueDateDateTime/udt:DateTimeString", "20261202"),
                Arguments.of("BT-10", AGREEMENT + "/ram:BuyerReference", "ABC-123"),
                Arguments.of("BT-12", AGREEMENT + "/ram:ContractReferencedDocument/ram:IssuerAssignedID",
                        "Vertrag vom 15.01.2026"),
                Arguments.of("BT-13", AGREEMENT + "/ram:BuyerOrderReferencedDocument/ram:IssuerAssignedID", "4500012345"),
                Arguments.of("BT-20", PAYMENT_TERMS + "/ram:Description",
                        "Ich bitte um Überweisung des Betrags bis zum 02.12.2026 auf das angegebene Konto."),
                Arguments.of("BT-27", SELLER + "/ram:Name", "Max Mustermann"),
                Arguments.of("BT-29", SELLER + "/ram:ID", "70001234"),
                Arguments.of("BT-31", SELLER + "/ram:SpecifiedTaxRegistration/ram:ID[@schemeID = 'VA']", "DE123456789"),
                Arguments.of("BT-34", SELLER + "/ram:URIUniversalCommunication/ram:URIID", "max@example.com"),
                Arguments.of("BT-34-1", SELLER + "/ram:URIUniversalCommunication/ram:URIID/@schemeID", "EM"),
                Arguments.of("BT-35", SELLER + "/ram:PostalTradeAddress/ram:LineOne", "Musterstraße 1"),
                Arguments.of("BT-37", SELLER + "/ram:PostalTradeAddress/ram:CityName", "Musterstadt"),
                Arguments.of("BT-38", SELLER + "/ram:PostalTradeAddress/ram:PostcodeCode", "12345"),
                Arguments.of("BT-40", SELLER + "/ram:PostalTradeAddress/ram:CountryID", "DE"),
                Arguments.of("BT-41", CONTACT + "/ram:PersonName", "Max Mustermann"),
                Arguments.of("BT-42", CONTACT + "/ram:TelephoneUniversalCommunication/ram:CompleteNumber",
                        "+49 000 0000000"),
                Arguments.of("BT-43", CONTACT + "/ram:EmailURIUniversalCommunication/ram:URIID", "max@example.com"),
                Arguments.of("BT-44", BUYER + "/ram:Name", "Beispiel GmbH"),
                Arguments.of("BT-46", BUYER + "/ram:ID", "K-4711"),
                Arguments.of("BT-49", BUYER + "/ram:URIUniversalCommunication/ram:URIID", "buchhaltung@example.com"),
                Arguments.of("BT-49-1", BUYER + "/ram:URIUniversalCommunication/ram:URIID/@schemeID", "EM"),
                Arguments.of("BT-50", BUYER + "/ram:PostalTradeAddress/ram:LineOne", "Beispielweg 2"),
                Arguments.of("BT-52", BUYER + "/ram:PostalTradeAddress/ram:CityName", "Beispielstadt"),
                Arguments.of("BT-53", BUYER + "/ram:PostalTradeAddress/ram:PostcodeCode", "54321"),
                Arguments.of("BT-55", BUYER + "/ram:PostalTradeAddress/ram:CountryID", "DE"),
                Arguments.of("BT-56", BUYER + "/ram:DefinedTradeContact/ram:PersonName", "Erika Musterfrau"),
                Arguments.of("BT-72", DELIVERY + "/ram:ActualDeliverySupplyChainEvent/ram:OccurrenceDateTime"
                        + "/udt:DateTimeString", "20261031"),
                Arguments.of("BT-73", SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:StartDateTime/udt:DateTimeString",
                        "20261001"),
                Arguments.of("BT-74", SETTLEMENT + "/ram:BillingSpecifiedPeriod/ram:EndDateTime/udt:DateTimeString",
                        "20261031"),
                Arguments.of("BT-83", SETTLEMENT + "/ram:PaymentReference", "Rechnung 302 vom 02.11.2026"),
                Arguments.of("BT-81", PAYMENT_MEANS + "/ram:TypeCode", "58"),
                Arguments.of("BT-84", PAYMENT_MEANS + "/ram:PayeePartyCreditorFinancialAccount/ram:IBANID",
                        "DE89370400440532013000"),
                Arguments.of("BT-86", PAYMENT_MEANS + "/ram:PayeeSpecifiedCreditorFinancialInstitution/ram:BICID",
                        "COBADEFFXXX"),
                Arguments.of("BT-106", SUMMATION + "/ram:LineTotalAmount", "3562.50"),
                Arguments.of("BT-109", SUMMATION + "/ram:TaxBasisTotalAmount", "3562.50"),
                Arguments.of("BT-110", SUMMATION + "/ram:TaxTotalAmount", "676.88"),
                Arguments.of("BT-110 currency", SUMMATION + "/ram:TaxTotalAmount/@currencyID", "EUR"),
                Arguments.of("BT-112", SUMMATION + "/ram:GrandTotalAmount", "4239.38"),
                Arguments.of("BT-115", SUMMATION + "/ram:DuePayableAmount", "4239.38"),
                Arguments.of("BT-116", TAX + "/ram:BasisAmount", "3562.50"),
                Arguments.of("BT-117", TAX + "/ram:CalculatedAmount", "676.88"),
                Arguments.of("BT-118", TAX + "/ram:CategoryCode", "S"),
                Arguments.of("BT-119", TAX + "/ram:RateApplicablePercent", "19"),
                Arguments.of("tax type", TAX + "/ram:TypeCode", "VAT"),
                Arguments.of("BT-122", ATTACHMENT + "/ram:IssuerAssignedID", "timesheet-2026-10.pdf"),
                Arguments.of("BG-24 type", ATTACHMENT + "/ram:TypeCode", "916"),
                Arguments.of("BT-123", ATTACHMENT + "/ram:Name", "Tätigkeitsbericht 10/2026"),
                Arguments.of("BT-125-1", ATTACHMENT + "/ram:AttachmentBinaryObject/@mimeCode", "application/pdf"),
                Arguments.of("BT-125-2", ATTACHMENT + "/ram:AttachmentBinaryObject/@filename", "timesheet-2026-10.pdf"),
                Arguments.of("BT-126", LINE + "/ram:AssociatedDocumentLineDocument/ram:LineID", "1"),
                Arguments.of("BT-129", LINE + "/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity", "37.50"),
                Arguments.of("BT-130", LINE + "/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity/@unitCode", "HUR"),
                Arguments.of("BT-131", LINE + "/ram:SpecifiedLineTradeSettlement"
                        + "/ram:SpecifiedTradeSettlementLineMonetarySummation/ram:LineTotalAmount", "3562.50"),
                Arguments.of("BT-146", LINE + "/ram:SpecifiedLineTradeAgreement/ram:NetPriceProductTradePrice"
                        + "/ram:ChargeAmount", "95.00"),
                Arguments.of("BT-151", LINE_TAX + "/ram:CategoryCode", "S"),
                Arguments.of("BT-152", LINE_TAX + "/ram:RateApplicablePercent", "19"),
                Arguments.of("line tax type", LINE_TAX + "/ram:TypeCode", "VAT"),
                Arguments.of("BT-153", LINE + "/ram:SpecifiedTradeProduct/ram:Name",
                        "Beratungs- und Entwicklungsleistungen"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("businessTerms")
    @SuppressWarnings("unused") // the first parameter only names the test case
    void writesTheBusinessTermToItsPlace(String businessTerm, String path, String expected) throws Exception {
        assertThat(invoice.value(path)).isEqualTo(expected);
    }

    @Test
    void writesTheAttachmentInBase64() throws Exception {
        assertThat(Base64.getDecoder().decode(invoice.value(ATTACHMENT + "/ram:AttachmentBinaryObject")))
                .isEqualTo(TestData.attachment().content());
    }

    @Test
    void writesTheCustomerNumberWithoutScheme() throws Exception {
        // BT-46-1 is optional; KoSIT accepts BT-46 without it (CiiValidationTest)
        assertThat(invoice.count(BUYER + "/ram:ID/@schemeID")).isZero();
        assertThat(invoice.count(BUYER + "/ram:GlobalID")).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodecTest#invoices")
    @SuppressWarnings("unused") // the first parameter only names the test case
    void writesNoEmptyElementsAndNothingThatTheModelDoesNotSay(String description, Invoice model) throws Exception {
        CiiXPath xml = xml(model);

        // an empty element gives a warning (PEPPOL-EN16931-R008)
        assertThat(xml.values("//*[not(*) and normalize-space() = '']")).isEmpty();
        // no allowances, charges, prepaid or rounding amounts, not even 0.00; no text of our own (BT-82)
        for (String element : List.of("ChargeTotalAmount", "AllowanceTotalAmount", "TotalPrepaidAmount",
                "RoundingAmount", "BasisQuantity", "Information", "TaxCurrencyCode")) {
            assertThat(xml.count("//ram:" + element)).as(element).isZero();
        }
    }

    @Nested
    class OptionalValues {

        @Test
        void areLeftOutIfMissing() throws Exception {
            CiiXPath xml = xml(InvoiceBuilder.copyOf(TestData.invoice())
                    .seller(new Seller("Max Mustermann", TestData.sellerAddress(), "DE123456789", null,
                            "DE89370400440532013000", null, "max@example.com", null))
                    .buyer(new Buyer("Beispiel GmbH", TestData.buyer().address(), "K-4711", null, null))
                    .references(References.NONE).paymentReference(null).attachments(List.of()).build());

            assertThat(xml.count(AGREEMENT + "/ram:BuyerReference")).isZero();
            assertThat(xml.count(AGREEMENT + "/ram:ContractReferencedDocument")).isZero();
            assertThat(xml.count(AGREEMENT + "/ram:BuyerOrderReferencedDocument")).isZero();
            assertThat(xml.count(SELLER + "/ram:ID")).isZero();
            assertThat(xml.count(CONTACT + "/ram:TelephoneUniversalCommunication")).isZero();
            assertThat(xml.count(PAYMENT_MEANS + "/ram:PayeeSpecifiedCreditorFinancialInstitution")).isZero();
            assertThat(xml.count(BUYER + "/ram:DefinedTradeContact")).isZero();
            assertThat(xml.count(BUYER + "/ram:URIUniversalCommunication")).isZero();
            assertThat(xml.count(ATTACHMENT)).isZero();
            assertThat(xml.count(SETTLEMENT + "/ram:PaymentReference")).isZero();
            assertThat(xml.value(CONTACT + "/ram:PersonName")).isEqualTo("Max Mustermann");
        }

        @Test
        void eachReferenceOnItsOwn() throws Exception {
            CiiXPath xml = xml(InvoiceBuilder.copyOf(TestData.invoice())
                    .references(new References(null, "4500012345", null, null)).build());

            assertThat(xml.value(AGREEMENT + "/ram:BuyerOrderReferencedDocument/ram:IssuerAssignedID"))
                    .isEqualTo("4500012345");
            assertThat(xml.count(AGREEMENT + "/ram:BuyerReference")).isZero();
            assertThat(xml.count(AGREEMENT + "/ram:ContractReferencedDocument")).isZero();
            assertThat(xml.count(SELLER + "/ram:ID")).isZero();
        }

        @Test
        void taxNumberWithSchemeFc() throws Exception {
            CiiXPath xml = xml(InvoiceBuilder.copyOf(TestData.invoice())
                    .seller(new Seller("Max Mustermann", TestData.sellerAddress(), null, "123/456/78901",
                            "DE89370400440532013000", null, "max@example.com", null)).build());

            assertThat(xml.value(SELLER + "/ram:SpecifiedTaxRegistration/ram:ID")).isEqualTo("123/456/78901"); // BT-32
            assertThat(xml.value(SELLER + "/ram:SpecifiedTaxRegistration/ram:ID/@schemeID")).isEqualTo("FC");
        }

        @Test
        void severalAttachmentsInTheirOrder() throws Exception {
            CiiXPath xml = xml(TestData.invoice(TestData.item(), List.of(TestData.attachment("a.pdf"),
                    TestData.attachment("b.pdf"))));

            assertThat(xml.values(ATTACHMENT + "/ram:AttachmentBinaryObject/@filename"))
                    .containsExactly("a.pdf", "b.pdf");
        }
    }

    @Nested
    class Amounts {

        @Test
        void inAnotherCurrencyAndVatRate() throws Exception {
            LineItem item = new LineItem("Beratung", new BigDecimal("37.5"), Unit.HOUR, new BigDecimal("95"),
                    new BigDecimal("7.50"));
            CiiXPath xml = xml(InvoiceBuilder.copyOf(TestData.invoice()).currency("DKK").item(item).build());

            assertThat(xml.value(SETTLEMENT + "/ram:InvoiceCurrencyCode")).isEqualTo("DKK");
            assertThat(xml.value(SUMMATION + "/ram:TaxTotalAmount/@currencyID")).isEqualTo("DKK");
            assertThat(xml.value(LINE_TAX + "/ram:RateApplicablePercent")).isEqualTo("7.5");
            assertThat(xml.value(TAX + "/ram:RateApplicablePercent")).isEqualTo("7.5");
            assertThat(xml.value(SUMMATION + "/ram:TaxTotalAmount")).isEqualTo("267.19");
            assertThat(xml.value(SUMMATION + "/ram:GrandTotalAmount")).isEqualTo("3829.69");
        }

        @ParameterizedTest(name = "JVM time zone {0}")
        @ValueSource(strings = {"Pacific/Kiritimati", "Pacific/Pago_Pago", "UTC"})
        void datesDoNotDependOnTheTimeZone(String zone) throws Exception {
            // Mustang shifted dates by a day in other time zones; LocalDate has none
            TimeZone original = TimeZone.getDefault();
            try {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                CiiXPath xml = xml(TestData.invoice());

                assertThat(xml.value(DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString")).isEqualTo("20261102");
                assertThat(xml.value(PAYMENT_TERMS + "/ram:DueDateDateTime/udt:DateTimeString")).isEqualTo("20261202");
            } finally {
                TimeZone.setDefault(original);
            }
        }
    }

    @Nested
    class SpecialCharacters {

        @Test
        void areEscaped() throws Exception {
            Invoice special = InvoiceBuilder.copyOf(TestData.invoice())
                    .buyer(new Buyer("Müller & Söhne <GmbH>", new Address("Weg \"A\" 1", "01067", "Dresden", "DE"),
                            "K-1", null, "O'Neil")).build();
            byte[] written = write(special);
            CiiXPath xml = new CiiXPath(written);

            assertThat(new String(written, StandardCharsets.UTF_8)).contains("Müller &amp; Söhne &lt;GmbH&gt;");
            assertThat(xml.value(BUYER + "/ram:Name")).isEqualTo("Müller & Söhne <GmbH>");
            assertThat(xml.value(BUYER + "/ram:PostalTradeAddress/ram:LineOne")).isEqualTo("Weg \"A\" 1");
            assertThat(xml.value(BUYER + "/ram:PostalTradeAddress/ram:PostcodeCode")).isEqualTo("01067");
            assertThat(xml.value(BUYER + "/ram:DefinedTradeContact/ram:PersonName")).isEqualTo("O'Neil");
        }
    }

    @Nested
    class Replacement {

        private static final String NOTE = "Diese Rechnung ersetzt Rechnung 301 vom 02.11.2026, die mit Stornorechnung"
                + " 303 vom 10.11.2026 storniert wurde.";

        @Test
        void isAnInvoiceThatRefersToTheCancelledInvoiceWithTheNote() throws Exception {
            CiiXPath replacement = xml(InvoiceBuilder.copyOf(TestData.invoice())
                    .precedingInvoice(new PrecedingInvoice("301", LocalDate.of(2026, 11, 2))).note(NOTE).build());

            assertThat(replacement.value(DOCUMENT + "/ram:TypeCode")).isEqualTo("380");
            assertThat(replacement.value(SETTLEMENT + "/ram:InvoiceReferencedDocument/ram:IssuerAssignedID"))
                    .isEqualTo("301"); // BT-25
            assertThat(replacement.value(SETTLEMENT + "/ram:InvoiceReferencedDocument/ram:FormattedIssueDateTime"
                    + "/qdt:DateTimeString")).isEqualTo("20261102"); // BT-26
            assertThat(replacement.value(DOCUMENT + "/ram:IncludedNote/ram:Content")).isEqualTo(NOTE); // BT-22
            // a normal invoice with due date and payment instructions
            assertThat(replacement.value(PAYMENT_TERMS + "/ram:DueDateDateTime/udt:DateTimeString"))
                    .isEqualTo("20261202");
            assertThat(replacement.count(SETTLEMENT + "/ram:SpecifiedTradeSettlementPaymentMeans")).isOne();
        }

        @Test
        void anInvoiceThatReplacesNothingHasNeither() throws Exception {
            CiiXPath invoice = xml(TestData.invoice());

            assertThat(invoice.count(SETTLEMENT + "/ram:InvoiceReferencedDocument")).isZero();
            assertThat(invoice.count(DOCUMENT + "/ram:IncludedNote")).isZero();
        }
    }

    @Nested
    class Cancellation {

        private static CiiXPath cancellation;

        @BeforeAll
        static void writeTheExampleCancellation() throws Exception {
            cancellation = xml(TestData.cancellation("Falscher Stundensatz"));
        }

        @Test
        void isACorrectedInvoiceThatRefersToTheCancelledInvoice() throws Exception {
            assertThat(cancellation.value(DOCUMENT + "/ram:ID")).isEqualTo("310");
            assertThat(cancellation.value(DOCUMENT + "/ram:TypeCode")).isEqualTo("384");
            assertThat(cancellation.value(DOCUMENT + "/ram:IssueDateTime/udt:DateTimeString")).isEqualTo("20261201");
            assertThat(cancellation.value(SETTLEMENT + "/ram:InvoiceReferencedDocument/ram:IssuerAssignedID"))
                    .isEqualTo("302"); // BT-25
            assertThat(cancellation.value(SETTLEMENT + "/ram:InvoiceReferencedDocument/ram:FormattedIssueDateTime"
                    + "/qdt:DateTimeString")).isEqualTo("20261102"); // BT-26
            assertThat(cancellation.value(SETTLEMENT + "/ram:InvoiceReferencedDocument/ram:FormattedIssueDateTime"
                    + "/qdt:DateTimeString/@format")).isEqualTo("102");
        }

        @Test
        void hasTheReasonAsInvoiceNote() throws Exception {
            assertThat(cancellation.value(DOCUMENT + "/ram:IncludedNote/ram:Content")) // BT-22
                    .isEqualTo("Falscher Stundensatz");
            assertThat(xml(TestData.cancellation()).count(DOCUMENT + "/ram:IncludedNote")).isZero();
        }

        @Test
        void repeatsTheOriginalWithNegativeQuantityAndAmounts() throws Exception {
            // KoSIT also accepts a wrong sign, so it is checked here
            assertThat(cancellation.value(LINE + "/ram:SpecifiedLineTradeDelivery/ram:BilledQuantity")).isEqualTo("-37.50");
            assertThat(cancellation.value(LINE + "/ram:SpecifiedLineTradeAgreement/ram:NetPriceProductTradePrice"
                    + "/ram:ChargeAmount")).isEqualTo("95.00"); // BR-27: the price is never negative
            assertThat(cancellation.value(LINE + "/ram:SpecifiedLineTradeSettlement"
                    + "/ram:SpecifiedTradeSettlementLineMonetarySummation/ram:LineTotalAmount")).isEqualTo("-3562.50");
            assertThat(cancellation.value(SUMMATION + "/ram:TaxBasisTotalAmount")).isEqualTo("-3562.50");
            assertThat(cancellation.value(SUMMATION + "/ram:TaxTotalAmount")).isEqualTo("-676.88");
            assertThat(cancellation.value(SUMMATION + "/ram:GrandTotalAmount")).isEqualTo("-4239.38");
            assertThat(cancellation.value(SUMMATION + "/ram:DuePayableAmount")).isEqualTo("-4239.38");
            assertThat(cancellation.value(TAX + "/ram:BasisAmount")).isEqualTo("-3562.50");
            assertThat(cancellation.value(TAX + "/ram:CalculatedAmount")).isEqualTo("-676.88");
        }

        @Test
        void hasNoDueDateAndNoBankDetailsButPaymentTerms() throws Exception {
            assertThat(cancellation.count(PAYMENT_TERMS + "/ram:DueDateDateTime")).isZero();
            assertThat(cancellation.count(PAYMENT_MEANS)).isZero();
            assertThat(cancellation.count(SETTLEMENT + "/ram:PaymentReference")).isZero();
            assertThat(cancellation.value(PAYMENT_TERMS + "/ram:Description"))
                    .isEqualTo("Wird mit der korrigierten Rechnung verrechnet.");
        }

        @Test
        void keepsTheReferencesOfTheOriginal() throws Exception {
            assertThat(cancellation.value(AGREEMENT + "/ram:BuyerReference")).isEqualTo("ABC-123");
            assertThat(cancellation.value(AGREEMENT + "/ram:ContractReferencedDocument/ram:IssuerAssignedID"))
                    .isEqualTo("Vertrag vom 15.01.2026");
        }
    }

    private static CiiXPath xml(Invoice invoice) throws Exception {
        return new CiiXPath(write(invoice));
    }

    private static byte[] write(Invoice invoice) throws Exception {
        return new XmlInvoiceCodec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
    }
}
