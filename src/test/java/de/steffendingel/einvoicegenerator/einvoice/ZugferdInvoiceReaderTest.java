package de.steffendingel.einvoicegenerator.einvoice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.StoredInvoice;
import de.steffendingel.einvoicegenerator.model.TestData;
import de.steffendingel.einvoicegenerator.pdf.OpenHtmlToPdfConverter;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Reading a stored e-invoice back; the e-invoices are created with steps ⑦ and ⑧. */
class ZugferdInvoiceReaderTest {

    private static final ZugferdInvoiceReader READER = new ZugferdInvoiceReader();

    private static byte[] pdf;
    private static String xml;
    private static byte[] eInvoice;

    @BeforeAll
    static void createEInvoice() throws IOException {
        pdf = new OpenHtmlToPdfConverter(null).convert("<html xmlns=\"http://www.w3.org/1999/xhtml\"><head>"
                + "<title>Rechnung</title></head><body style=\"font-family: Carlito\"><p>Rechnung</p></body></html>");
        xml = new String(new ZugferdXmlGenerator().generateXml(TestData.invoice(), List.of()), StandardCharsets.UTF_8);
        eInvoice = embed(xml);
    }

    private static byte[] embed(String xml) throws IOException {
        return new ZugferdXmlEmbedder().embed(pdf, xml.getBytes(StandardCharsets.UTF_8));
    }

    /** The example XML with one text replaced; fails if the text is not there, so that a test cannot pass by chance. */
    private static String replaced(String text, String replacement) {
        return replaced(xml, text, replacement);
    }

    private static String replaced(String xml, String text, String replacement) {
        assertThat(xml).contains(text);
        return xml.replace(text, replacement);
    }

    @Test
    void readsTheExampleInvoice() throws IOException {
        assertThat(READER.read(eInvoice))
                .usingRecursiveComparison()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .isEqualTo(TestData.storedInvoice());
    }

    @Test
    void readsQuantityPriceAndVatRateWithoutTrailingZeros() throws IOException {
        StoredInvoice read = READER.read(eInvoice);

        // the XML has 37.5000, 95.0000 and 19.00
        assertThat(read.hours()).isEqualTo(new BigDecimal("37.5"));
        assertThat(read.hourlyRate()).isEqualTo(new BigDecimal("95"));
        assertThat(read.vatRate()).isEqualTo(new BigDecimal("19"));
        assertThat(read.grossAmount()).isEqualTo(new BigDecimal("4239.38"));
    }

    @Test
    void readsAnInvoiceWithoutReferences() throws IOException {
        Invoice invoice = TestData.invoice(References.NONE);
        byte[] withoutReferences = new ZugferdXmlEmbedder().embed(pdf,
                new ZugferdXmlGenerator().generateXml(invoice, List.of()));

        assertThat(READER.read(withoutReferences).references()).isEqualTo(References.NONE);
    }

    @Nested
    class Dates {

        @ParameterizedTest(name = "JVM time zone {0}")
        @ValueSource(strings = {"Europe/Berlin", "America/Los_Angeles", "Pacific/Kiritimati", "Pacific/Pago_Pago", "UTC"})
        void doNotDependOnTheTimeZone(String zone) throws Exception {
            assertThat(datesInTimeZone(zone)).containsExactly(
                    LocalDate.of(2026, 11, 2), LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31));
        }

        @Test
        void surviveATimeZoneChangeAtRuntime() throws Exception {
            // Mustang keeps the zone of its first use per thread for some of the dates it parses
            TimeZone original = TimeZone.getDefault();
            try {
                READER.read(eInvoice); // formatter created in this thread
                TimeZone.setDefault(TimeZone.getTimeZone(original.getRawOffset() > 0 ? "America/New_York" : "Asia/Tokyo"));
                StoredInvoice read = READER.read(eInvoice);

                assertThat(read.invoiceDate()).isEqualTo(LocalDate.of(2026, 11, 2));
                assertThat(read.period().from()).isEqualTo(LocalDate.of(2026, 10, 1));
                assertThat(read.period().to()).isEqualTo(LocalDate.of(2026, 10, 31));
            } finally {
                TimeZone.setDefault(original);
            }
        }

        /**
         * Reads the e-invoice in a new thread after switching the default time zone, like a JVM that was
         * started in that zone (Mustang creates some of its date formatters per thread).
         */
        private static List<LocalDate> datesInTimeZone(String zone) throws Exception {
            TimeZone original = TimeZone.getDefault();
            AtomicReference<Object> result = new AtomicReference<>();
            try {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));
                Thread thread = new Thread(() -> {
                    try {
                        StoredInvoice read = READER.read(eInvoice);
                        result.set(List.of(read.invoiceDate(), read.period().from(), read.period().to()));
                    } catch (Exception e) {
                        result.set(e);
                    }
                });
                thread.start();
                thread.join();
            } finally {
                TimeZone.setDefault(original);
            }
            if (result.get() instanceof Exception e) {
                throw e;
            }
            @SuppressWarnings("unchecked")
            List<LocalDate> dates = (List<LocalDate>) result.get();
            return dates;
        }

        @Test
        void mustBeInFormat102() throws IOException {
            byte[] other = embed(replaced("<udt:DateTimeString format=\"102\">20261102</udt:DateTimeString>",
                    "<udt:DateTimeString format=\"203\">202611021200</udt:DateTimeString>"));

            assertThatThrownBy(() -> READER.read(other))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("the invoice date (BT-2) is not in format 102 (yyyyMMdd)");
        }

        @Test
        void mustBeValid() throws IOException {
            byte[] invalid = embed(replaced("<udt:DateTimeString format=\"102\">20261001</udt:DateTimeString>",
                    "<udt:DateTimeString format=\"102\">20261032</udt:DateTimeString>"));

            assertThatThrownBy(() -> READER.read(invalid))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("the period start (BT-73) is not a valid date: 20261032");
        }

        @Test
        void theBillingPeriodIsRequired() throws IOException {
            String withoutPeriod = xml.replaceAll("(?s)<ram:BillingSpecifiedPeriod>.*</ram:BillingSpecifiedPeriod>", "");
            assertThat(withoutPeriod).isNotEqualTo(xml);
            byte[] invalid = embed(withoutPeriod);

            assertThatThrownBy(() -> READER.read(invalid))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("the period start (BT-73) is missing");
        }
    }

    @Nested
    class Files {

        @Test
        void mustBeAPdf() {
            assertThatThrownBy(() -> READER.read(xml.getBytes(StandardCharsets.UTF_8)))
                    .isInstanceOf(IOException.class)
                    .hasMessage("the e-invoice is not a PDF file");
        }

        @Test
        void mustNotBeDamaged() {
            byte[] damaged = Arrays.copyOf(eInvoice, 200);

            assertThatThrownBy(() -> READER.read(damaged))
                    .isInstanceOf(IOException.class)
                    .hasMessageStartingWith("cannot read the PDF: ");
        }

        @Test
        void mustContainXml() {
            assertThatThrownBy(() -> READER.read(pdf))
                    .isInstanceOf(IOException.class)
                    .hasMessage("the PDF contains no e-invoice XML");
        }

        @Test
        void mustContainWellFormedXml() throws IOException {
            byte[] broken = embed(xml.substring(0, xml.length() / 2));

            assertThatThrownBy(() -> READER.read(broken))
                    .isInstanceOf(IOException.class)
                    .hasMessageStartingWith("cannot parse the e-invoice XML: ");
        }
    }

    /** XML that does not fit the invoices of this tool. */
    @Nested
    class Cancellation {

        @Test
        void readsTheExampleCancellation() throws IOException {
            assertThat(READER.read(embed(cancellationXml())))
                    .usingRecursiveComparison()
                    .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                    .isEqualTo(TestData.storedCancellation());
        }

        @Test
        void readsNegativeHoursAndAmounts() throws IOException {
            StoredInvoice read = READER.read(embed(cancellationXml()));

            assertThat(read.isCancellation()).isTrue();
            assertThat(read.hours()).isEqualTo(new BigDecimal("-37.5"));
            assertThat(read.hourlyRate()).isEqualTo(new BigDecimal("95"));
            assertThat(read.netAmount()).isEqualTo(new BigDecimal("-3562.50"));
            assertThat(read.grossAmount()).isEqualTo(new BigDecimal("-4239.38"));
            assertThat(read.precedingInvoice()).isEqualTo(new PrecedingInvoice("302", LocalDate.of(2026, 11, 2)));
        }

        @ParameterizedTest(name = "JVM time zone {0}")
        @ValueSource(strings = {"America/Los_Angeles", "Pacific/Kiritimati"})
        void readsTheDateOfThePrecedingInvoiceIndependentOfTheTimeZone(String zone) throws IOException {
            byte[] cancellation = embed(cancellationXml());
            TimeZone original = TimeZone.getDefault();
            try {
                TimeZone.setDefault(TimeZone.getTimeZone(zone));

                assertThat(READER.read(cancellation).precedingInvoice().invoiceDate()).isEqualTo(LocalDate.of(2026, 11, 2));
            } finally {
                TimeZone.setDefault(original);
            }
        }
    }

    private static String cancellationXml() throws IOException {
        return new String(new ZugferdXmlGenerator().generateXml(TestData.cancellation(), List.of()),
                StandardCharsets.UTF_8);
    }

    @Nested
    class Structure {

        private static final String DOES_NOT_FIT = "the e-invoice does not fit the invoices of this tool: ";

        private void assertRejected(String xml, String reason) throws IOException {
            byte[] invalid = embed(xml);
            assertThatThrownBy(() -> READER.read(invalid))
                    .isInstanceOf(IOException.class)
                    .hasMessage(DOES_NOT_FIT + reason);
        }

        @Test
        void onlyCommercialInvoicesAndCancellations() throws IOException {
            assertRejected(replaced("<ram:TypeCode>380</ram:TypeCode>", "<ram:TypeCode>381</ram:TypeCode>"),
                    "type code 381 instead of 380 (invoice) or 384 (cancellation)");
        }

        @Test
        void noPrecedingInvoiceForAnInvoice() throws IOException {
            assertRejected(replaced("</ram:SpecifiedTradeSettlementHeaderMonetarySummation>",
                    "</ram:SpecifiedTradeSettlementHeaderMonetarySummation><ram:InvoiceReferencedDocument>"
                            + "<ram:IssuerAssignedID>301</ram:IssuerAssignedID></ram:InvoiceReferencedDocument>"),
                    "an invoice (type code 380) must not refer to a preceding invoice (BT-25)");
        }

        @Test
        void positiveHoursForAnInvoice() throws IOException {
            String negative = replaced(cancellationXml(), "<ram:TypeCode>384</ram:TypeCode>",
                    "<ram:TypeCode>380</ram:TypeCode>");
            assertRejected(negative.replaceAll("(?s)<ram:InvoiceReferencedDocument>.*?</ram:InvoiceReferencedDocument>", ""),
                    "the hours of an invoice must be greater than 0: -37.5");
        }

        @Test
        void aPrecedingInvoiceForACancellation() throws IOException {
            assertRejected(cancellationXml().replaceAll("(?s)<ram:InvoiceReferencedDocument>.*?"
                            + "</ram:InvoiceReferencedDocument>", ""),
                    "a cancellation (type code 384) must refer to exactly one preceding invoice (BT-25), not 0");
        }

        @Test
        void theDateOfThePrecedingInvoice() throws IOException {
            assertRejected(cancellationXml().replaceAll("(?s)<ram:FormattedIssueDateTime>.*?"
                            + "</ram:FormattedIssueDateTime>", ""),
                    "the date of the preceding invoice (BT-26) is missing");
        }

        @Test
        void negativeHoursForACancellation() throws IOException {
            String positive = replaced(xml, "<ram:TypeCode>380</ram:TypeCode>", "<ram:TypeCode>384</ram:TypeCode>");
            positive = replaced(positive, "</ram:SpecifiedTradeSettlementHeaderMonetarySummation>",
                    "</ram:SpecifiedTradeSettlementHeaderMonetarySummation><ram:InvoiceReferencedDocument>"
                            + "<ram:IssuerAssignedID>301</ram:IssuerAssignedID><ram:FormattedIssueDateTime>"
                            + "<qdt:DateTimeString format=\"102\">20261001</qdt:DateTimeString>"
                            + "</ram:FormattedIssueDateTime></ram:InvoiceReferencedDocument>");
            assertRejected(positive, "the hours of a cancellation must be less than 0: 37.5");
        }

        @Test
        void exactlyOneLineItem() throws IOException {
            // two lines of 18.75 hours: the totals stay the same, so only the number of lines is wrong
            String half = replaced("37.5000</ram:BilledQuantity>", "18.7500</ram:BilledQuantity>");
            half = replaced(half, "<ram:LineTotalAmount>3562.50</ram:LineTotalAmount>\n        </ram:Specified"
                    + "TradeSettlementLineMonetarySummation>", "<ram:LineTotalAmount>1781.25</ram:LineTotalAmount>\n"
                    + "        </ram:SpecifiedTradeSettlementLineMonetarySummation>");
            String line = half.substring(half.indexOf("<ram:IncludedSupplyChainTradeLineItem>"),
                    half.indexOf("</ram:IncludedSupplyChainTradeLineItem>")
                            + "</ram:IncludedSupplyChainTradeLineItem>".length());

            assertRejected(half.replace(line, line + line), "2 line items instead of one");
        }

        @Test
        void lineItemInHours() throws IOException {
            assertRejected(replaced("unitCode=\"HUR\"", "unitCode=\"DAY\""),
                    "the line item is not in hours (unit HUR): DAY");
        }

        @Test
        void onlyTheStandardVatRate() throws IOException {
            assertRejected(replaced("<ram:CategoryCode>S</ram:CategoryCode>", "<ram:CategoryCode>AE</ram:CategoryCode>"),
                    "not exactly one VAT category S");
        }

        @Test
        void noRoundingAmount() throws IOException {
            String rounded = replaced("<ram:TotalPrepaidAmount>0.00</ram:TotalPrepaidAmount>",
                    "<ram:RoundingAmount>0.02</ram:RoundingAmount><ram:TotalPrepaidAmount>0.00</ram:TotalPrepaidAmount>");
            assertRejected(replaced(rounded, "<ram:DuePayableAmount>4239.38</ram:DuePayableAmount>",
                    "<ram:DuePayableAmount>4239.40</ram:DuePayableAmount>"), "it contains a rounding amount: 0.02");
        }

        @Test
        void noPrepaidAmount() throws IOException {
            String prepaid = replaced("<ram:TotalPrepaidAmount>0.00</ram:TotalPrepaidAmount>",
                    "<ram:TotalPrepaidAmount>100.00</ram:TotalPrepaidAmount>");
            assertRejected(replaced(prepaid, "<ram:DuePayableAmount>4239.38</ram:DuePayableAmount>",
                    "<ram:DuePayableAmount>4139.38</ram:DuePayableAmount>"),
                    "the amount due is not the gross amount (prepaid amount 100.00)");
        }

        @Test
        void amountsWithTwoDecimals() throws IOException {
            assertRejected(replaced("<ram:TaxBasisTotalAmount>3562.50</ram:TaxBasisTotalAmount>",
                    "<ram:TaxBasisTotalAmount>3562.5</ram:TaxBasisTotalAmount>"),
                    "netAmount must have exactly two decimals: 3562.5");
        }

        @Test
        void totalsThatDoNotMatchTheLineItem() throws IOException {
            String wrong = replaced("<ram:GrandTotalAmount>4239.38</ram:GrandTotalAmount>",
                    "<ram:GrandTotalAmount>4239.39</ram:GrandTotalAmount>");
            byte[] invalid = embed(replaced(wrong, "<ram:DuePayableAmount>4239.38</ram:DuePayableAmount>",
                    "<ram:DuePayableAmount>4239.39</ram:DuePayableAmount>"));

            // Mustang's own check of the totals
            assertThatThrownBy(() -> READER.read(invalid))
                    .isInstanceOf(IOException.class)
                    .hasMessageStartingWith("cannot read the e-invoice XML: Payable total in XML is 4239.39");
        }
    }
}
