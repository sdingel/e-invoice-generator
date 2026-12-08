package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.LineItem;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.References;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

/** Step 1 of writing a ZUGFeRD invoice: the HTML from the template. */
class HtmlCreatorTest {

    @TempDir
    Path tempDir;

    private static String create(Invoice invoice) throws IOException, InvoiceValidationException {
        return new HtmlCreator(null, null, DisplayFormat.defaults(), BANK_ACCOUNT).create(invoice);
    }

    private HtmlCreator own(String template) throws IOException {
        return new HtmlCreator(Files.writeString(tempDir.resolve("own.ftlh"), template), null,
                DisplayFormat.defaults(), BANK_ACCOUNT);
    }

    private static Invoice withBuyer(Buyer buyer) {
        return InvoiceBuilder.copyOf(TestData.invoice()).buyer(buyer).build();
    }

    /** Parses the output as XML, as openhtmltopdf does; fails if it is not well-formed. */
    private static void assertWellFormedXhtml(String xhtml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.newDocumentBuilder().parse(new InputSource(new StringReader(xhtml)));
    }

    /** A row of the information block of the built-in template. */
    private static String infoRow(String label, String value) {
        return "<td class=\"label\">" + label + ":</td><td>" + value + "</td>";
    }

    @Nested
    class BuiltInTemplate {

        @Test
        void containsTheInvoiceDataInGermanFormat() throws Exception {
            String html = create(TestData.invoice());

            assertThat(html)
                    .contains("Rechnung Nr. 302")
                    .contains(infoRow("Rechnungsdatum", "02.11.2026"))
                    .contains("01.10.26 – 31.10.26")
                    .contains("37,50")
                    .contains("Stunden")
                    .contains("95,00 €")
                    .contains("3.562,50 €")
                    .contains("Summe (netto)")
                    .contains("Umsatzsteuer 19 %")
                    .contains("676,88 €")
                    .contains("4.239,38 €")
                    .contains("Ich bitte um Überweisung des Betrags bis zum 02.12.2026"
                            + " auf das angegebene Konto.")
                    .contains("Vielen Dank für den Auftrag!");
        }

        @Test
        void containsTheSeller() throws Exception {
            assertThat(create(TestData.invoice()))
                    .contains("Max Mustermann")
                    .contains("Musterstraße 1")
                    .contains("12345 Musterstadt")
                    .doesNotContain("D-12345")
                    .contains("USt-IdNr.: DE123456789")
                    .contains("Beispielbank Musterstadt")
                    .contains("IBAN: DE89 3704 0044 0532 0130 00")
                    .doesNotContain("BIC")
                    .contains("max@example.com")
                    .contains("Tel.: +49 000 0000000");
        }

        @Test
        void showsTheTaxNumberIfThereIsNoVatId() throws Exception {
            Seller seller = new Seller("Max Mustermann", TestData.sellerAddress(), null, "123/456/78901",
                    "DE89370400440532013000", "COBADEFFXXX", "max@example.com", null);

            String html = create(InvoiceBuilder.copyOf(TestData.invoice()).seller(seller).build());

            assertThat(html).contains("Steuernummer: 123/456/78901").doesNotContain("USt-IdNr.").doesNotContain("BIC")
                    .doesNotContain("Tel.");
        }

        @Test
        void containsBuyerItemAndAttachments() throws Exception {
            assertThat(create(TestData.invoice()))
                    .contains("Beispiel GmbH")
                    .contains("Erika Musterfrau")
                    .contains("Beispielweg 2")
                    .contains("54321 Beispielstadt")
                    .contains("Beratungs- und Entwicklungsleistungen")
                    .contains("Anlagen")
                    .contains("Tätigkeitsbericht 10/2026");
        }

        @Test
        void omitsTheContactIfMissing() throws Exception {
            Buyer buyer = TestData.buyer();

            String html = create(withBuyer(new Buyer(buyer.name(), buyer.address(), buyer.customerNumber(), null,
                    null)));

            assertThat(html).doesNotContain("Erika Musterfrau");
        }

        @Test
        void showsTheContactOnALineOfItsOwnBelowTheCompanyNameWithoutZuHaenden() throws Exception {
            String html = create(TestData.invoice());

            assertThat(html).contains("Beispiel GmbH<br/>").contains("Erika Musterfrau<br/>").doesNotContain("z. Hd.");
            assertThat(html.indexOf("Beispiel GmbH")).isLessThan(html.indexOf("Erika Musterfrau"));
            assertThat(html.indexOf("Erika Musterfrau")).isLessThan(html.indexOf("Beispielweg 2"));
        }

        @Test
        void hasNoSenderLineAboveTheRecipient() throws Exception {
            assertThat(create(TestData.invoice())).doesNotContain("Max Mustermann, Musterstraße 1");
        }

        @Test
        void showsNeitherCustomerNumberNorInvoiceEmailOfTheCustomer() throws Exception {
            Buyer buyer = TestData.buyer();

            assertThat(create(TestData.invoice()))
                    .doesNotContain(buyer.customerNumber())
                    .doesNotContain(buyer.email())
                    .doesNotContain("Kundennummer");
        }

        @Test
        void hasNoHintOnTheElectronicInvoice() throws Exception {
            assertThat(create(TestData.invoice())).doesNotContainIgnoringCase("e-rechnung")
                    .doesNotContainIgnoringCase("elektronisch").doesNotContainIgnoringCase("zugferd");
        }

        @Test
        void showsTheReferencesInTheInformationBlockAndTheContractInTheIntroSentence() throws Exception {
            String html = create(TestData.invoice());

            assertThat(html)
                    .contains(infoRow("Bestellnummer", "4500012345"))
                    .contains(infoRow("Referenz", "ABC-123"))
                    .contains(infoRow("Lieferantennummer", "70001234"))
                    .doesNotContain("Unsere")
                    .doesNotContain("Vertrag:")
                    .contains("Gemäß unserem Vertrag vom 15.01.2026 werden folgende Leistungen in Rechnung gestellt:");
            // the date is the last line of the information block (DIN 5008)
            assertThat(html.indexOf("Bestellnummer")).isLessThan(html.indexOf("Referenz"));
            assertThat(html.indexOf("Referenz")).isLessThan(html.indexOf("Lieferantennummer"));
            assertThat(html.indexOf("Lieferantennummer")).isLessThan(html.indexOf("Rechnungsdatum"));
            assertThat(html.indexOf("Rechnung Nr. 302")).isLessThan(html.indexOf("Gemäß unserem"));
        }

        @Test
        void hasNoSalutationAndNoClosing() throws Exception {
            assertThat(create(TestData.invoice()))
                    .doesNotContain("Sehr geehrte")
                    .doesNotContain("Mit freundlichen Grüßen")
                    .contains("Vielen Dank für den Auftrag!");
        }

        @Test
        void hasNoIntroSentenceWithoutContract() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).references(References.NONE).build();

            assertThat(create(invoice)).doesNotContain("Gemäß").doesNotContain("in Rechnung gestellt");
        }

        @Test
        void showsOnlyTheReferencesThatArePresent() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice())
                    .references(new References(null, "4500012345", null, null)).build();

            assertThat(create(invoice))
                    .contains(infoRow("Bestellnummer", "4500012345"))
                    .doesNotContain("Vertrag")
                    .doesNotContain("Referenz")
                    .doesNotContain("Lieferantennummer");
        }

        @Test
        void listsAllAttachments() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).attachments(List.of(
                    new Attachment("a.pdf", "Tätigkeitsbericht 10/2026", new byte[] {1}),
                    new Attachment("b.pdf", "Reisekosten 10/2026", new byte[] {1}))).build();

            assertThat(create(invoice)).contains("Tätigkeitsbericht 10/2026").contains("Reisekosten 10/2026")
                    .doesNotContain("a.pdf");
        }

        @Test
        void omitsAttachmentsSectionWithoutAttachments() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).attachments(List.of()).build();

            assertThat(create(invoice)).doesNotContain("Anlagen");
        }

        @Test
        void escapesSpecialCharactersAndStaysWellFormed() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice())
                    .buyer(new Buyer("Müller & Söhne <GmbH>", new Address("Weg \"A\" 1", "54321", "Ort", "DE"),
                            "K-1", null, "<Chef>"))
                    .item(new LineItem("Beratung & Entwicklung", TestData.item().quantity(), TestData.item().unit(),
                            TestData.item().unitPrice(), TestData.item().vatRate()))
                    .references(new References("Vertrag <A&B>", null, null, null))
                    .build();

            String html = create(invoice);

            assertThat(html)
                    .contains("Müller &amp; Söhne &lt;GmbH&gt;")
                    .contains("Beratung &amp; Entwicklung")
                    .contains("&lt;Chef&gt;<br/>")
                    .contains("Gemäß unserem Vertrag &lt;A&amp;B&gt; werden")
                    .doesNotContain("<GmbH>");
            assertWellFormedXhtml(html);
        }

        @Test
        void producesWellFormedXhtml() throws Exception {
            assertWellFormedXhtml(create(TestData.invoice()));
        }
    }

    /** The part of the built-in template for cancellations. */
    @Nested
    class Cancellation {

        @Test
        void isTitledStornorechnungAndCancelsTheOriginalCompletely() throws Exception {
            String html = create(TestData.cancellation());

            assertThat(html)
                    .contains("<title>Stornorechnung Nr. 310</title>")
                    .contains("<meta name=\"subject\" content=\"Stornorechnung Nr. 310\"/>")
                    .contains("<p class=\"title\">Stornorechnung Nr. 310</p>")
                    .contains(infoRow("Rechnungsdatum", "01.12.2026"))
                    .contains("Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig storniert.")
                    .doesNotContain("in Rechnung gestellt")
                    .doesNotContain("Grund der Stornierung")
                    .contains("Wird mit der korrigierten Rechnung verrechnet.")
                    .doesNotContain("Vielen Dank für den Auftrag!")
                    .doesNotContain("Anlagen")
                    .doesNotContain("Gutschrift");
        }

        @Test
        void showsTheBankDetailsInTheFooterLikeAnInvoice() throws Exception {
            // the cancellation has none in the model (and the XML): the footer takes them from bankAccount
            assertThat(TestData.cancellation().seller().iban()).isNull();

            String footer = footer(create(TestData.cancellation()));

            assertThat(footer)
                    .contains("Beispielbank Musterstadt")
                    .contains("IBAN: DE89 3704 0044 0532 0130 00")
                    .doesNotContain("BIC")
                    .isEqualTo(footer(create(TestData.invoice())));
        }

        private static String footer(String html) {
            int start = html.indexOf("<div class=\"footer\">");
            int end = html.indexOf("<table class=\"letterhead\">");
            assertThat(start).isNotNegative().isLessThan(end);
            return html.substring(start, end);
        }

        @Test
        void showsQuantityAndAmountsWithAMinusSignButNotTheRate() throws Exception {
            assertThat(create(TestData.cancellation()))
                    .contains("Gesamtpreis")
                    .contains("Rechnungsbetrag")
                    .contains(">-37,50<")
                    .contains(">95,00 €<")
                    .contains(">-3.562,50 €<")
                    .contains(">-676,88 €<")
                    .contains(">-4.239,38 €<")
                    .doesNotContain("-95,00");
        }

        @Test
        void showsTheReasonIfGiven() throws Exception {
            String html = create(TestData.cancellation("Falscher Stundensatz & Zeitraum"));

            assertThat(html).contains("Grund der Stornierung: Falscher Stundensatz &amp; Zeitraum");
            assertWellFormedXhtml(html);
        }

        @Test
        void anInvoiceIsStillTitledRechnung() throws Exception {
            assertThat(create(TestData.invoice()))
                    .contains("<title>Rechnung Nr. 302</title>")
                    .contains("<meta name=\"subject\" content=\"Rechnung Nr. 302\"/>")
                    .doesNotContain("Storn");
        }
    }

    /** The part of the built-in template for an invoice that replaces a cancelled invoice. */
    @Nested
    class Replacement {

        private static Invoice replacement(String note) {
            return InvoiceBuilder.copyOf(TestData.invoice())
                    .precedingInvoice(new PrecedingInvoice("301", LocalDate.of(2026, 11, 2))).note(note).build();
        }

        @Test
        void showsTheNoteBeforeTheSentenceAboutTheContract() throws Exception {
            String html = create(replacement("Diese Rechnung ersetzt Rechnung 301 vom 02.11.2026, die mit"
                    + " Stornorechnung 303 vom 10.11.2026 storniert wurde."));

            assertThat(html)
                    .contains("<title>Rechnung Nr. 302</title>")
                    .containsSubsequence("<p>Diese Rechnung ersetzt Rechnung 301 vom 02.11.2026, die mit Stornorechnung"
                            + " 303 vom 10.11.2026 storniert wurde.</p>", "Gemäß unserem Vertrag vom 15.01.2026")
                    .doesNotContain("Storno ")
                    .doesNotContain("storniert.</p>");
            assertWellFormedXhtml(html);
        }

        @Test
        void escapesTheNote() throws Exception {
            String html = create(replacement("Ersetzt <301> & mehr"));

            assertThat(html).contains("<p>Ersetzt &lt;301&gt; &amp; mehr</p>");
            assertWellFormedXhtml(html);
        }

        @Test
        void anInvoiceThatReplacesNothingHasNoNote() throws Exception {
            assertThat(create(TestData.invoice())).doesNotContain("ersetzt");
        }
    }

    @Nested
    class BankDetails {

        private HtmlCreator creator;

        @BeforeEach
        void createCreator() throws IOException {
            creator = own("<p>${bankAccount.iban} ${bankAccount.bic!\"-\"} ${invoice.seller.iban!\"-\"}</p>");
        }

        @Test
        void areTheConfiguredOnesForAnInvoiceAndACancellation() throws Exception {
            assertThat(creator.create(TestData.invoice()))
                    .isEqualTo("<p>DE89370400440532013000 COBADEFFXXX DE89370400440532013000</p>");
            assertThat(creator.create(TestData.cancellation()))
                    .isEqualTo("<p>DE89370400440532013000 COBADEFFXXX -</p>");
        }

        @Test
        void mayHaveNoBic() throws Exception {
            HtmlCreator withoutBic = new HtmlCreator(null, null, DisplayFormat.defaults(),
                    new BankAccount("DE89370400440532013000", null));
            Seller seller = TestData.seller();
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice()).seller(new Seller(seller.name(),
                    seller.address(), seller.vatId(), null, seller.iban(), null, seller.email(), null)).build();

            assertThat(withoutBic.create(invoice)).contains("IBAN: DE89 3704 0044 0532 0130 00");
        }

        @Test
        void mustBeThoseOfTheInvoice() {
            Seller seller = TestData.seller();
            Invoice otherIban = InvoiceBuilder.copyOf(TestData.invoice()).seller(new Seller(seller.name(),
                    seller.address(), seller.vatId(), null, "AT611904300234573201", seller.bic(), seller.email(),
                    null)).build();
            Invoice otherBic = InvoiceBuilder.copyOf(TestData.invoice()).seller(new Seller(seller.name(),
                    seller.address(), seller.vatId(), null, seller.iban(), null, seller.email(), null)).build();

            assertThatThrownBy(() -> creator.create(otherIban))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the bank details of the invoice (IBAN AT611904300234573201, BIC COBADEFFXXX) differ"
                            + " from the configured ones (IBAN DE89370400440532013000, BIC COBADEFFXXX)");
            assertThatThrownBy(() -> creator.create(otherBic))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the bank details of the invoice (IBAN DE89370400440532013000, no BIC) differ"
                            + " from the configured ones (IBAN DE89370400440532013000, BIC COBADEFFXXX)");
        }
    }

    @Nested
    class Logo {

        @Test
        void isOmittedWithoutLogo() throws Exception {
            assertThat(create(TestData.invoice())).doesNotContain("<img");
        }

        @Test
        void isGivenToTheTemplateAsUri() throws Exception {
            String html = new HtmlCreator(null, "file:/config/logo.pdf", DisplayFormat.defaults(), BANK_ACCOUNT)
                    .create(TestData.invoice());

            assertThat(html).contains("<img src=\"file:/config/logo.pdf\"");
        }
    }

    @Nested
    class OwnTemplate {

        @Test
        void isUsedInsteadOfTheBuiltInOne() throws Exception {
            HtmlCreator creator = own("<p>${invoice.invoiceNumber} ${invoice.buyer.name}"
                    + " ${format.money(invoice.totals.grossAmount)} ${invoice.buyer.customerNumber}</p>");

            assertThat(creator.create(TestData.invoice())).isEqualTo("<p>302 Beispiel GmbH 4.239,38 € K-4711</p>");
        }

        @Test
        void providesTheCurrency() throws Exception {
            HtmlCreator creator = own("<p>Alle Beträge in ${invoice.currency}</p>");
            Invoice inDkk = InvoiceBuilder.copyOf(TestData.invoice()).currency("DKK").build();

            assertThat(creator.create(TestData.invoice())).isEqualTo("<p>Alle Beträge in EUR</p>");
            assertThat(creator.create(inDkk)).isEqualTo("<p>Alle Beträge in DKK</p>");
        }

        @Test
        void providesOnlyInvoiceFormatBankAccountAndLogo() throws Exception {
            HtmlCreator creator = own("<p>${.data_model?keys?sort?join(\",\")}</p>");

            assertThat(creator.create(TestData.invoice())).isEqualTo("<p>bankAccount,format,invoice</p>");
        }

        @Test
        void usesTheConfiguredFormats() throws Exception {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"),
                    "<p>${format.money(invoice.totals.grossAmount)} ${format.hours(invoice.item.quantity)}"
                            + " ${format.vatRate(invoice.item.vatRate)} ${format.date(invoice.invoiceDate)}"
                            + " ${format.shortDate(invoice.dueDate)} ${format.month(invoice.period.from)}</p>");
            DisplayFormat english = new DisplayFormat("MM/dd/yyyy", "M/d/yy", "yyyy-MM", "€#,##0.00", "#,##0.0#",
                    "0 %", ".", ",");

            String html = new HtmlCreator(template, null, english, BANK_ACCOUNT).create(TestData.invoice());

            assertThat(html).isEqualTo("<p>€4,239.38 37.5 19 % 11/02/2026 12/2/26 2026-10</p>");
        }

        @Test
        void printsNumbersWithoutHelperIndependentOfTheLocale() throws Exception {
            HtmlCreator creator = own("<p>${invoice.item.quantity} ${invoice.totals.grossAmount}"
                    + " ${invoice.item.vatRate * 1000}</p>");
            Locale before = Locale.getDefault();
            Locale.setDefault(Locale.GERMANY);
            try {
                assertThat(creator.create(TestData.invoice())).isEqualTo("<p>37.5 4239.38 19000</p>");
            } finally {
                Locale.setDefault(before);
            }
        }

        @Test
        void reportsErrorsWithTemplateNameAndPositionAsValidationFinding() throws IOException {
            HtmlCreator creator = new HtmlCreator(Files.writeString(tempDir.resolve("broken.ftlh"),
                    "<p>\n${invoice.buyer.nam}</p>"), null, DisplayFormat.defaults(), BANK_ACCOUNT);

            assertThatThrownBy(() -> creator.create(TestData.invoice()))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("error in template broken.ftlh: ")
                    .hasMessageContaining("invoice.buyer.nam")
                    .hasMessageContaining("line 2");
        }

        @Test
        void reportsSyntaxErrorsAtConstruction() throws IOException {
            Path template = Files.writeString(tempDir.resolve("syntax.ftlh"), "<p><#if></p>");

            assertThatThrownBy(() -> new HtmlCreator(template, null, DisplayFormat.defaults(), BANK_ACCOUNT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("syntax.ftlh");
        }

        @Test
        void cannotIncludeOtherTemplates() throws IOException {
            Files.writeString(tempDir.resolve("other.ftlh"), "<p>other</p>");
            HtmlCreator creator = own("<#include \"other.ftlh\">");

            assertThatThrownBy(() -> creator.create(TestData.invoice()))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("other.ftlh");
        }

        @Test
        void cannotCreateJavaObjects() throws IOException {
            HtmlCreator creator = own(
                    "<#assign exec = \"freemarker.template.utility.Execute\"?new()>${exec(\"echo hacked\")}");

            assertThatThrownBy(() -> creator.create(TestData.invoice()))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("own.ftlh")
                    .hasMessageContaining("freemarker.template.utility.Execute");
        }

        @Test
        void mustExist() {
            assertThatThrownBy(() -> new HtmlCreator(tempDir.resolve("missing.ftlh"), null, DisplayFormat.defaults(),
                    BANK_ACCOUNT))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("template not found");
        }
    }
}
