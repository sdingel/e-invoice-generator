package de.steffendingel.einvoicegenerator.xml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.TestData;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Reading: every violated reading rule is a hard error with a message that names the problem, and what is not
 * interpreted is ignored. Each case changes the XML of the example invoice (or cancellation) in one place.
 */
class CiiReaderTest {

    private static final XmlInvoiceCodec CODEC = new XmlInvoiceCodec();
    private static final String INVOICE = write(TestData.invoice());
    private static final String CANCELLATION = write(TestData.cancellation("Falscher Stundensatz"));

    /** The VAT of the line item and the VAT breakdown, each exactly as written. */
    private static final String LINE_TAX = INVOICE.substring(INVOICE.indexOf("<ram:ApplicableTradeTax>"),
            INVOICE.indexOf("</ram:ApplicableTradeTax>"));
    private static final String TAX = INVOICE.substring(INVOICE.lastIndexOf("<ram:ApplicableTradeTax>"),
            INVOICE.lastIndexOf("</ram:ApplicableTradeTax>"));
    private static final String CURRENCY = "<ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode>";

    @Test
    void readsTheExampleInvoice() throws Exception {
        assertThat(read(INVOICE)).isEqualTo(TestData.invoice());
        assertThat(read(CANCELLATION)).isEqualTo(TestData.cancellation("Falscher Stundensatz"));
    }

    /** Reading rule 1 and format detection: values are checked and must occur once. */
    static Stream<Arguments> invalidValues() {
        return Stream.of(
                Arguments.of("not XML", (UnaryOperator<String>) xml -> "%PDF-1.7",
                        "not a readable XML document: Content is not allowed in prolog."),
                Arguments.of("a DOCTYPE, e.g. with an external entity", replace("<rsm:CrossIndustryInvoice ",
                        "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>\n<rsm:CrossIndustryInvoice "),
                        "not a readable XML document: DOCTYPE is disallowed"),
                Arguments.of("UBL instead of CII", (UnaryOperator<String>) xml ->
                                "<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"/>",
                        "not a CII invoice: the root element is {urn:oasis:names:specification:ubl:schema:xsd:Invoice-2}"
                                + "Invoice instead of {urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100}"
                                + "CrossIndustryInvoice"),
                Arguments.of("another specification (XRechnung)", replace("<ram:ID>urn:cen.eu:en16931:2017</ram:ID>",
                        "<ram:ID>urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0</ram:ID>"),
                        "the specification identifier (BT-24) is"
                                + " \"urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0\" instead of"
                                + " \"urn:cen.eu:en16931:2017\""),
                Arguments.of("missing invoice number", replace("<ram:ID>302</ram:ID>", ""),
                        "the invoice number (BT-1) is missing"),
                Arguments.of("twice the buyer name", replace("<ram:Name>Beispiel GmbH</ram:Name>",
                        "<ram:Name>Beispiel GmbH</ram:Name><ram:Name>Andere GmbH</ram:Name>"),
                        "the buyer name (BT-44) occurs 2 times instead of once"),
                Arguments.of("an invalid date", replace(">20261102<", ">20261131<"),
                        "the invoice date (BT-2) is not a valid date in format 102 (yyyyMMdd): 20261131"),
                Arguments.of("another date format", replace("<udt:DateTimeString format=\"102\">20261102",
                        "<udt:DateTimeString format=\"610\">20261102"),
                        "the format of the invoice date (BT-2) is \"610\" instead of \"102\""),
                Arguments.of("a number with exponent", replace("<ram:ChargeAmount>95.00<", "<ram:ChargeAmount>9.5E1<"),
                        "the unit price (BT-146) is not a decimal number: 9.5E1"),
                Arguments.of("an empty number", replace("<ram:ChargeAmount>95.00<", "<ram:ChargeAmount><"),
                        "the unit price (BT-146) is not a decimal number: "),
                Arguments.of("more than two decimals", replace("<ram:ChargeAmount>95.00<", "<ram:ChargeAmount>95.001<"),
                        "line item: unitPrice must have at most two decimals: 95.001"),
                Arguments.of("a negative unit price", replace("<ram:ChargeAmount>95.00<", "<ram:ChargeAmount>-95.00<"),
                        "line item: unitPrice must be positive: -95.00"),
                Arguments.of("a gross amount that is not net + VAT", replaceAll(">4239.38<", ">4239.37<"),
                        "totals: grossAmount must be netAmount + vatAmount = 4239.38, but is 4239.37"),
                Arguments.of("a VAT amount that is not calculated by the rule",
                        replaceAll(">676.88<", ">676.87<").andThen(replaceAll(">4239.38<", ">4239.37<")),
                        "invoice: vatAmount must be netAmount × vatRate / 100 = 676.88, but is 676.87"),
                Arguments.of("an IBAN with wrong check digits", replace("DE89370400440532013000", "DE89370400440532013001"),
                        "seller: iban has wrong check digits: DE89370400440532013001"),
                Arguments.of("an invoice without bank details", removeElement("ram:SpecifiedTradeSettlementPaymentMeans"),
                        "invoice: the seller of an invoice must have an iban"),
                Arguments.of("an invoice with a preceding invoice but no note",
                        replace("</ram:ApplicableHeaderTradeSettlement>",
                        "<ram:InvoiceReferencedDocument><ram:IssuerAssignedID>301</ram:IssuerAssignedID>"
                                + "<ram:FormattedIssueDateTime><qdt:DateTimeString format=\"102\">20261001"
                                + "</qdt:DateTimeString></ram:FormattedIssueDateTime></ram:InvoiceReferencedDocument>"
                                + "</ram:ApplicableHeaderTradeSettlement>"),
                        "invoice: an invoice has a precedingInvoice and a note both or neither"),
                Arguments.of("an invoice with a note but no preceding invoice", replace("</ram:IssueDateTime>",
                        "</ram:IssueDateTime><ram:IncludedNote><ram:Content>Hinweis</ram:Content></ram:IncludedNote>"),
                        "invoice: an invoice has a precedingInvoice and a note both or neither"),
                Arguments.of("an attachment that is not Base64", replace(">JVBERg==<", ">JVBERg=!<"),
                        "the content of attachment 1 (BT-125) is not valid Base64: "),
                Arguments.of("an attachment without content", replace(">JVBERg==<", "><"),
                        "attachment 1: content must not be empty"),
                Arguments.of("an attachment without file name", replace(" filename=\"timesheet-2026-10.pdf\"", ""),
                        "the file name of attachment 1 (BT-125-2) is missing"));
    }

    /** Values that the writer derives from the model by a fixed rule must be the derived ones. */
    static Stream<Arguments> inconsistentDerivedValues() {
        return Stream.of(
                Arguments.of("line net amount", replace("<ram:LineTotalAmount>3562.50</ram:LineTotalAmount>\n"
                                + "        </ram:SpecifiedTradeSettlementLineMonetarySummation>",
                        "<ram:LineTotalAmount>3562.49</ram:LineTotalAmount>\n"
                                + "        </ram:SpecifiedTradeSettlementLineMonetarySummation>"),
                        "the line net amount (BT-131) (3562.49) differs from the net amount (BT-109) (3562.50)"),
                Arguments.of("sum of the line net amounts", replace("<ram:LineTotalAmount>3562.50</ram:LineTotalAmount>\n"
                                + "        <ram:TaxBasisTotalAmount>",
                        "<ram:LineTotalAmount>3562.51</ram:LineTotalAmount>\n        <ram:TaxBasisTotalAmount>"),
                        "the sum of the line net amounts (BT-106) (3562.51) differs from the net amount (BT-109)"
                                + " (3562.50)"),
                Arguments.of("taxable amount", replace("<ram:BasisAmount>3562.50<", "<ram:BasisAmount>3000.00<"),
                        "the taxable amount (BT-116) (3000.00) differs from the net amount (BT-109) (3562.50)"),
                Arguments.of("VAT amount of the category", replace("<ram:CalculatedAmount>676.88<",
                        "<ram:CalculatedAmount>676.00<"),
                        "the VAT amount of the category (BT-117) (676.00) differs from the VAT amount (BT-110) (676.88)"),
                Arguments.of("amount due", replace("<ram:DuePayableAmount>4239.38<", "<ram:DuePayableAmount>0.00<"),
                        "the amount due (BT-115) (0.00) differs from the gross amount (BT-112) (4239.38)"),
                Arguments.of("VAT rate", replace(TAX, TAX.replace(">19<", ">7<")),
                        "the VAT rate (BT-119) (7) differs from the VAT rate of the line item (BT-152) (19)"),
                Arguments.of("currency of the VAT amount", replace("currencyID=\"EUR\"", "currencyID=\"USD\""),
                        "the currency of the VAT amount (BT-110) is \"USD\" instead of \"EUR\""),
                Arguments.of("delivery date", replace(">20261031</udt:DateTimeString>\n        </ram:OccurrenceDateTime>",
                        ">20261030</udt:DateTimeString>\n        </ram:OccurrenceDateTime>"),
                        "the delivery date (BT-72) (2026-10-30) differs from the end of the billing period (BT-74)"
                                + " (2026-10-31)"),
                Arguments.of("seller contact", replace("<ram:PersonName>Max Mustermann<",
                        "<ram:PersonName>Erika Musterfrau<"),
                        "the seller contact (BT-41) is \"Erika Musterfrau\" instead of \"Max Mustermann\""),
                Arguments.of("e-mail of the seller contact", replace("<ram:URIID>max@example.com<",
                        "<ram:URIID>info@example.com<"),
                        "the e-mail address of the seller contact (BT-43) is \"info@example.com\" instead of"
                                + " \"max@example.com\""));
    }

    /** Reading rule 2: fixed values of the template on which the meaning of a read value depends. */
    static Stream<Arguments> otherFixedValues() {
        return Stream.of(
                Arguments.of("credit note", replace("<ram:TypeCode>380<", "<ram:TypeCode>381<"),
                        "the invoice type code (BT-3) is \"381\" instead of \"380\" (invoice) or \"384\" (cancellation)"),
                Arguments.of("unit day", replace("unitCode=\"HUR\"", "unitCode=\"DAY\""),
                        "the unit (BT-130) is \"DAY\" instead of \"HUR\""),
                Arguments.of("VAT category of the line item", replace(LINE_TAX, LINE_TAX.replace(">S<", ">Z<")),
                        "the VAT category of the line item (BT-151) is \"Z\" instead of \"S\""),
                Arguments.of("VAT category of the breakdown", replace(TAX, TAX.replace(">S<", ">E<")),
                        "the VAT category of the VAT breakdown (BT-118) is \"E\" instead of \"S\""),
                Arguments.of("another tax", replace(LINE_TAX, LINE_TAX.replace(">VAT<", ">GST<")),
                        "the tax type of the line item is \"GST\" instead of \"VAT\""),
                Arguments.of("payment means", replace("<ram:TypeCode>58<", "<ram:TypeCode>30<"),
                        "the payment means (BT-81) is \"30\" instead of \"58\""),
                Arguments.of("scheme of an e-mail address", replace("schemeID=\"EM\">buchhaltung",
                        "schemeID=\"0088\">buchhaltung"),
                        "the scheme of the electronic address of the buyer (BT-49) is \"0088\" instead of \"EM\""),
                Arguments.of("another document type", replace("<ram:TypeCode>916<", "<ram:TypeCode>130<"),
                        "the type code of attachment 1 (BG-24) is \"130\" instead of \"916\""),
                Arguments.of("another MIME type", replace("mimeCode=\"application/pdf\"", "mimeCode=\"image/png\""),
                        "the MIME type of attachment 1 (BT-125-1) is \"image/png\" instead of \"application/pdf\""),
                Arguments.of("a document reference without attachment", removeElement("ram:AttachmentBinaryObject"),
                        "the MIME type of attachment 1 (BT-125-1) is missing"));
    }

    /** Reading rule 3: elements that the tool never writes and that would change the meaning. */
    static Stream<Arguments> forbiddenElements() {
        String settlementEnd = "</ram:ApplicableHeaderTradeSettlement>";
        return Stream.of(
                Arguments.of("second line item", duplicate("ram:IncludedSupplyChainTradeLineItem"),
                        "2 line items (BG-25) instead of one"),
                Arguments.of("second VAT breakdown", duplicate("ram:ApplicableTradeTax>\n        <ram:CalculatedAmount"),
                        "2 VAT breakdowns (BG-23) instead of one"),
                Arguments.of("second payment means", duplicate("ram:SpecifiedTradeSettlementPaymentMeans"),
                        "2 payment instructions (BG-16) instead of one"),
                forbidden("SpecifiedTradeAllowanceCharge", "an allowance or charge (BG-20, BG-21, BG-27, BG-28)",
                        replace(settlementEnd, "<ram:SpecifiedTradeAllowanceCharge/>" + settlementEnd)),
                forbidden("AppliedTradeAllowanceCharge", "a price discount (BT-147)",
                        replace("</ram:NetPriceProductTradePrice>",
                                "</ram:NetPriceProductTradePrice><ram:GrossPriceProductTradePrice><ram:ChargeAmount>"
                                        + "100.00</ram:ChargeAmount><ram:AppliedTradeAllowanceCharge/>"
                                        + "</ram:GrossPriceProductTradePrice>")),
                forbidden("SpecifiedLogisticsServiceCharge", "a logistics service charge",
                        replace(settlementEnd, "<ram:SpecifiedLogisticsServiceCharge/>" + settlementEnd)),
                forbidden("AllowanceTotalAmount", "a sum of allowances (BT-107)",
                        replace("<ram:TaxBasisTotalAmount>", "<ram:AllowanceTotalAmount>0.00</ram:AllowanceTotalAmount>"
                                + "<ram:TaxBasisTotalAmount>")),
                forbidden("ChargeTotalAmount", "a sum of charges (BT-108)",
                        replace("<ram:TaxBasisTotalAmount>", "<ram:ChargeTotalAmount>0.00</ram:ChargeTotalAmount>"
                                + "<ram:TaxBasisTotalAmount>")),
                forbidden("RoundingAmount", "a rounding amount (BT-114)",
                        replace("<ram:DuePayableAmount>", "<ram:RoundingAmount>0.00</ram:RoundingAmount>"
                                + "<ram:DuePayableAmount>")),
                forbidden("BasisQuantity", "a price base quantity (BT-149)",
                        replace("</ram:ChargeAmount>", "</ram:ChargeAmount>"
                                + "<ram:BasisQuantity unitCode=\"HUR\">1</ram:BasisQuantity>")),
                forbidden("TotalPrepaidAmount", "a prepaid amount (BT-113)",
                        replace("<ram:DuePayableAmount>", "<ram:TotalPrepaidAmount>0.00</ram:TotalPrepaidAmount>"
                                + "<ram:DuePayableAmount>")),
                forbidden("SpecifiedAdvancePayment", "an advance payment",
                        replace(settlementEnd, "<ram:SpecifiedAdvancePayment/>" + settlementEnd)),
                forbidden("PayeeTradeParty", "a payee other than the seller (BG-10)",
                        replace(CURRENCY, CURRENCY + "<ram:PayeeTradeParty><ram:Name>Factoring AG</ram:Name>"
                                + "</ram:PayeeTradeParty>")),
                forbidden("TaxCurrencyCode", "a VAT accounting currency (BT-6)",
                        replace(CURRENCY, "<ram:TaxCurrencyCode>USD</ram:TaxCurrencyCode>" + CURRENCY)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource({"invalidValues", "inconsistentDerivedValues", "otherFixedValues", "forbiddenElements"})
    @SuppressWarnings("unused") // the first parameter only names the test case
    void rejects(String description, Function<String, String> change, String message) {
        assertThatThrownBy(() -> read(change.apply(INVOICE)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessageStartingWith(message);
    }

    /** Invoices created before #107 have no payment reference. */
    @Test
    void readsAnInvoiceWithoutPaymentReference() throws Exception {
        assertThat(read(removeElement("ram:PaymentReference").apply(INVOICE)))
                .isEqualTo(InvoiceBuilder.copyOf(TestData.invoice()).paymentReference(null).build());
    }

    @Test
    void rejectsTwoPaymentReferences() {
        assertThatThrownBy(() -> read(duplicate("ram:PaymentReference").apply(INVOICE)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the payment reference (BT-83) occurs 2 times instead of once");
    }

    @Test
    void rejectsACancellationWithPaymentReference() {
        assertThatThrownBy(() -> read(CANCELLATION.replace(CURRENCY,
                "<ram:PaymentReference>Rechnung 310 vom 01.12.2026</ram:PaymentReference>" + CURRENCY)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("invoice: a cancellation has no paymentReference");
    }

    @Test
    void rejectsACancellationThatRefersToTwoInvoices() {
        assertThatThrownBy(() -> read(duplicate("ram:InvoiceReferencedDocument").apply(CANCELLATION)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("2 preceding invoices (BG-3) instead of at most one");
    }

    /** Values that the model requires depending on the type are a validation error, not a NullPointerException. */
    @Test
    void rejectsAnInvoiceWithoutDueDate() {
        assertThatThrownBy(() -> read(removeElement("ram:DueDateDateTime").apply(INVOICE)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the due date (BT-9) is missing");
    }

    @Test
    void rejectsACancellationWithoutPrecedingInvoice() {
        assertThatThrownBy(() -> read(removeElement("ram:InvoiceReferencedDocument").apply(CANCELLATION)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the preceding invoice (BG-3) is missing");
    }

    @Test
    void rejectsACancellationWithBankDetails() {
        String paymentMeans = lines(INVOICE, "ram:SpecifiedTradeSettlementPaymentMeans");

        assertThatThrownBy(() -> read(CANCELLATION.replace(CURRENCY, CURRENCY + paymentMeans)))
                .isInstanceOf(InvoiceValidationException.class)
                .hasMessage("invoice: the seller of a cancellation has no bank details");
    }

    /** The message of the XML parser is English like the rest, whatever the default locale (#86). */
    @Test
    void reportsParserErrorsInEnglishInAnyLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);

            assertThatThrownBy(() -> read("x"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("not a readable XML document: Content is not allowed in prolog.");
        } finally {
            Locale.setDefault(before);
        }
    }

    /** Reading rule 4: everything that is not interpreted is ignored. */
    static Stream<Arguments> ignoredContent() {
        return Stream.of(
                Arguments.of("a comment", replace("<rsm:ExchangedDocument>",
                        "<!-- generated by another tool --><rsm:ExchangedDocument>")),
                Arguments.of("a business process (BT-23)", replace("<rsm:ExchangedDocumentContext>",
                        "<rsm:ExchangedDocumentContext><ram:BusinessProcessSpecifiedDocumentContextParameter>"
                                + "<ram:ID>A1</ram:ID></ram:BusinessProcessSpecifiedDocumentContextParameter>")),
                Arguments.of("another line ID", replace("<ram:LineID>1<", "<ram:LineID>A<")),
                Arguments.of("another ID of the attachment (BT-122)",
                        replace("<ram:IssuerAssignedID>timesheet-2026-10.pdf<", "<ram:IssuerAssignedID>TS-1<")),
                Arguments.of("a legal registration of the buyer (BT-47)", replace("<ram:Name>Beispiel GmbH</ram:Name>",
                        "<ram:Name>Beispiel GmbH</ram:Name><ram:SpecifiedLegalOrganization><ram:ID>HRB 1</ram:ID>"
                                + "</ram:SpecifiedLegalOrganization>")),
                Arguments.of("an unknown element", replace(CURRENCY, CURRENCY + "<x:Extra xmlns:x=\"urn:example\"/>")),
                Arguments.of("other namespace prefixes", (UnaryOperator<String>) xml -> xml.replace("ram:", "r:")
                        .replace("xmlns:ram=", "xmlns:r=")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("ignoredContent")
    @SuppressWarnings("unused") // the first parameter only names the test case
    void ignores(String description, Function<String, String> change) throws Exception {
        assertThat(read(change.apply(INVOICE))).isEqualTo(TestData.invoice());
    }

    private static Arguments forbidden(String element, String description, UnaryOperator<String> change) {
        return Arguments.of(element, change, "the invoice contains " + description + " (ram:" + element
                + "), which this tool never writes");
    }

    /** Replaces text that occurs exactly once, so that a case cannot pass because it changes nothing. */
    private static UnaryOperator<String> replace(String text, String replacement) {
        return xml -> {
            assertThat(xml.split(java.util.regex.Pattern.quote(text), -1)).as("occurrences of %s", text).hasSize(2);
            return xml.replace(text, replacement);
        };
    }

    private static UnaryOperator<String> replaceAll(String text, String replacement) {
        return xml -> {
            assertThat(xml).contains(text);
            return xml.replace(text, replacement);
        };
    }

    /** Removes the first element with the name, with its lines. */
    private static UnaryOperator<String> removeElement(String name) {
        return xml -> xml.replace(lines(xml, name), "");
    }

    /** Repeats the first element that starts with the text (a name and possibly what follows it), with its lines. */
    private static UnaryOperator<String> duplicate(String start) {
        return xml -> {
            String element = lines(xml, start);
            return xml.replace(element, element + element);
        };
    }

    /** The complete lines of the first element that starts with the text, up to its end tag. */
    private static String lines(String xml, String start) {
        String name = start.split(">")[0];
        int from = xml.indexOf("<" + start);
        assertThat(from).as("<%s", start).isNotNegative();
        from = xml.lastIndexOf('\n', from) + 1;
        String endTag = "</" + name + ">";
        int to = xml.indexOf(endTag, from) + endTag.length() + 1; // with the line break
        return xml.substring(from, to);
    }

    private static Invoice read(String xml) throws InvoiceValidationException {
        InvoiceWithFormat read = CODEC.readInvoice(xml.getBytes(StandardCharsets.UTF_8));
        assertThat(read.format()).isEqualTo(InvoiceFormat.CII);
        return read.invoice();
    }

    private static String write(Invoice invoice) {
        try {
            return new String(CODEC.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII)),
                    StandardCharsets.UTF_8);
        } catch (InvoiceValidationException e) {
            throw new IllegalStateException(e);
        }
    }
}
