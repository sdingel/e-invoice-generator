package de.steffendingel.einvoicegenerator.xml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.api.Unit;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** The XML layer through its interface: round trip, unsupported format and the read-back check. */
public class XmlInvoiceCodecTest {

    private static final XmlInvoiceCodec CODEC = new XmlInvoiceCodec();

    /** Models that differ in everything optional; the names show up in the test report. */
    public static Stream<Arguments> invoices() {
        return Stream.of(
                Arguments.of("example with all references, contact, e-mail and one attachment", TestData.invoice()),
                Arguments.of("without references", InvoiceBuilder.copyOf(TestData.invoice()).references(References.NONE)
                        .build()),
                Arguments.of("only an order number", InvoiceBuilder.copyOf(TestData.invoice())
                        .references(new References(null, "4500012345", null, null)).build()),
                Arguments.of("buyer without contact and e-mail", InvoiceBuilder.copyOf(TestData.invoice())
                        .buyer(new Buyer("Beispiel GmbH", TestData.buyer().address(), "K-4711", null, null)).build()),
                Arguments.of("without payment reference (before #107)", InvoiceBuilder.copyOf(TestData.invoice())
                        .paymentReference(null).build()),
                Arguments.of("without attachments", TestData.invoice(TestData.item(), List.of())),
                Arguments.of("several attachments", TestData.invoice(TestData.item(), List.of(
                        TestData.attachment("timesheet-2026-10.pdf"),
                        new Attachment("travel.pdf", "Reisekosten 10/2026", "%PDF-1.7 travel".getBytes())))),
                Arguments.of("seller with tax number, without VAT ID, BIC and phone", InvoiceBuilder.copyOf(TestData.invoice())
                        .seller(new Seller("Max Mustermann", TestData.sellerAddress(), null, "123/456/78901",
                                "DE89370400440532013000", null, "max@example.com", null)).build()),
                Arguments.of("seller with VAT ID and tax number", InvoiceBuilder.copyOf(TestData.invoice())
                        .seller(new Seller("Max Mustermann", TestData.sellerAddress(), "DE123456789",
                                "123/456/78901", "DE89370400440532013000", "COBADEFF", "max@example.com",
                                "+49 000 0000000")).build()),
                Arguments.of("other currency and VAT rate", InvoiceBuilder.copyOf(TestData.invoice())
                        .currency("DKK").item(item("37.25", "1234.56", "7.5")).build()),
                Arguments.of("special characters", InvoiceBuilder.copyOf(TestData.invoice())
                        .buyer(new Buyer("Müller & Söhne <GmbH> \"Ost\" 'West'",
                                new Address("Weg \"A\" 1", "01067", "Dresden", "DE"), "K&1", "a&b@example.com",
                                "Zoë <Chefin>"))
                        .paymentTerms("Zahlbar bis 02.12.2026 ohne Abzug.\nVielen Dank & bis bald!")
                        .paymentReference("RE 302 <Müller & Söhne>").build()),
                Arguments.of("cancellation without reason", TestData.cancellation()),
                Arguments.of("cancellation with reason", TestData.cancellation("Falscher Stundensatz")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invoices")
    @SuppressWarnings("unused") // the first parameter only names the test case
    void readsBackTheWrittenInvoice(String description, Invoice invoice) throws Exception {
        byte[] xml = CODEC.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));

        InvoiceWithFormat read = CODEC.readInvoice(xml);

        assertThat(read.format()).isEqualTo(InvoiceFormat.CII);
        assertThat(read.invoice()).isEqualTo(invoice);
    }

    @Test
    void supportsOnlyCii() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> CODEC.writeInvoice(new InvoiceWithFormat(TestData.invoice(), InvoiceFormat.ZUGFERD)))
                .withMessage("the XML layer writes only CII, not ZUGFERD");
        assertThatNullPointerException().isThrownBy(() -> CODEC.writeInvoice(null));
        assertThatNullPointerException().isThrownBy(() -> CODEC.readInvoice(null));
    }

    @Nested
    class ReadBackCheck {

        @Test
        void rejectsACharacterThatXmlDoesNotAllow() {
            Invoice invoice = TestData.cancellation("Falscher\u0007Stundensatz");

            assertThatThrownBy(() -> write(invoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("the written XML cannot be read back: not a readable XML document: ")
                    .hasMessageContaining("0x7");
        }

        @Test
        void rejectsACarriageReturnThatTheParserWouldTurnIntoALineFeed() {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).paymentTerms("Zahlbar bis 02.12.2026.\r\nDanke.")
                    .build();

            assertThatThrownBy(() -> write(invoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the written XML does not read back to the same invoice: paymentTerms is"
                            + " \"Zahlbar bis 02.12.2026.\\nDanke.\" instead of \"Zahlbar bis 02.12.2026.\\r\\nDanke.\"");
        }

        @Test
        void keepsLeadingAndTrailingSpaces() throws Exception {
            // the reader takes values exactly as written, so spaces survive; the model does not trim either
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).paymentTerms(" Zahlbar sofort. ").build();

            assertThat(CODEC.readInvoice(write(invoice)).invoice().paymentTerms()).isEqualTo(" Zahlbar sofort. ");
        }

        private byte[] write(Invoice invoice) throws InvoiceValidationException {
            return CODEC.writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.CII));
        }
    }

    private static LineItem item(String quantity, String unitPrice, String vatRate) {
        return new LineItem("Beratung", new BigDecimal(quantity), Unit.HOUR, new BigDecimal(unitPrice),
                new BigDecimal(vatRate));
    }
}
