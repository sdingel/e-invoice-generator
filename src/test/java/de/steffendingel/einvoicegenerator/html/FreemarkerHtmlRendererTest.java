package de.steffendingel.einvoicegenerator.html;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Seller;
import de.steffendingel.einvoicegenerator.config.Settings;
import de.steffendingel.einvoicegenerator.format.CancellationNote;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.format.PaymentNote;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.TestData;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.xml.sax.InputSource;

class FreemarkerHtmlRendererTest {

    private static final List<String> ATTACHMENTS = List.of("Stundennachweis 10/2026");

    @TempDir
    Path tempDir;

    private static String render(Invoice invoice) throws IOException {
        return new FreemarkerHtmlRenderer().renderHtml(invoice, ATTACHMENTS);
    }

    /** Parses the output as XML, as openhtmltopdf does; fails if it is not well-formed. */
    private static void assertWellFormedXhtml(String xhtml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.newDocumentBuilder().parse(new InputSource(new StringReader(xhtml)));
    }

    @Nested
    class BuiltInTemplate {

        @Test
        void containsTheInvoiceDataInGermanFormat() throws IOException {
            String html = render(TestData.invoice());

            assertThat(html)
                    .contains("Rechnung Nr. 302")
                    .contains("Rechnungsdatum: 02.11.2026")
                    .contains("01.10.26 – 31.10.26")
                    .contains("37,50")
                    .contains("95,00 €")
                    .contains("3.562,50 €")
                    .contains("Umsatzsteuer 19 %")
                    .contains("676,88 €")
                    .contains("4.239,38 €")
                    .contains("Zahlbar bis 02.12.2026 ohne Abzug.")
                    .contains("Vielen Dank für Ihren Auftrag!");
        }

        @Test
        void takesXmlRelevantSellerDataFromTheSettings() throws IOException {
            String html = render(TestData.invoice());

            assertThat(html)
                    .contains("Max Mustermann")
                    .contains("Musterstraße 1")
                    .contains("D-12345 Musterstadt")
                    .contains("USt-IdNr.: DE123456789")
                    .contains("IBAN: DE89 3704 0044 0532 0130 00")
                    .contains("BIC: COBADEFFXXX")
                    .contains("max@example.com")
                    .contains("Tel. +49 000 0000000");
        }

        @Test
        void showsTheTaxNumberIfThereIsNoVatId() throws IOException {
            Seller seller = new Seller("Max Mustermann", TestData.sellerAddress(), null, "123/456/78901",
                    "DE89370400440532013000", null, "max@example.com", null);
            Invoice invoice = TestData.invoice(seller);

            String html = render(invoice);

            assertThat(html).contains("Steuernummer: 123/456/78901").doesNotContain("USt-IdNr.").doesNotContain("BIC:")
                    .doesNotContain("Tel.");
        }

        @Test
        void containsCustomerAndAttachments() throws IOException {
            String html = render(TestData.invoice());

            assertThat(html)
                    .contains("Beispiel GmbH")
                    .contains("Beispielweg 2")
                    .contains("54321 Beispielstadt")
                    .contains("Beratungs- und Entwicklungsleistungen")
                    .contains("Anlagen")
                    .contains("Stundennachweis 10/2026");
        }

        @Test
        void usesTheFreeFieldsIfPresent() throws IOException {
            Customer customer = TestData.customerWithFields(Map.of("ansprechpartner", "z. Hd. Erika Musterfrau"));

            assertThat(render(TestData.invoice(customer))).contains("z. Hd. Erika Musterfrau");
        }

        @Test
        void fallsBackIfFreeFieldsAreMissing() throws IOException {
            assertThat(render(TestData.invoice(TestData.customerWithFields(Map.of())))).doesNotContain("z. Hd.");
        }

        @Test
        void showsTheReferencesBelowTheInvoiceDateAndTheContractInTheIntroSentence() throws IOException {
            String html = render(TestData.invoice());

            assertThat(html)
                    .contains("Ihre Bestellnummer: 4500012345")
                    .contains("Ihre Referenz: ABC-123")
                    .contains("Lieferantennummer: 70001234")
                    .doesNotContain("Unsere")
                    .doesNotContain("Vertrag:")
                    .contains("Gemäß unserem Vertrag vom 15.01.2026 werden folgende Leistungen in Rechnung gestellt:");
            assertThat(html.indexOf("Rechnungsdatum:")).isLessThan(html.indexOf("Ihre Bestellnummer:"));
            assertThat(html.indexOf("Rechnung Nr. 302")).isLessThan(html.indexOf("Gemäß unserem"));
        }

        @Test
        void hasNoSalutationAndNoClosing() throws IOException {
            assertThat(render(TestData.invoice()))
                    .doesNotContain("Sehr geehrte")
                    .doesNotContain("Mit freundlichen Grüßen")
                    .contains("Vielen Dank für Ihren Auftrag!");
        }

        @Test
        void hasNoIntroSentenceWithoutContract() throws IOException {
            assertThat(render(TestData.invoice(References.NONE)))
                    .doesNotContain("Gemäß")
                    .doesNotContain("in Rechnung gestellt");
        }

        @Test
        void showsOnlyTheReferencesThatArePresent() throws IOException {
            String html = render(TestData.invoice(new References(null, "4500012345", null, null)));

            assertThat(html)
                    .contains("Ihre Bestellnummer: 4500012345")
                    .doesNotContain("Vertrag")
                    .doesNotContain("Ihre Referenz")
                    .doesNotContain("Lieferantennummer");
        }

        @Test
        void usesTheReferencesOfTheInvoiceNotTheConfiguredOnes() throws IOException {
            Customer customer = TestData.customerWithReferences(new References(null, References.ASK, null, null));

            String html = render(TestData.invoice(customer, new References(null, "4500099999", null, null)));

            assertThat(html).contains("Ihre Bestellnummer: 4500099999").doesNotContain("&lt;ask&gt;");
        }

        @Test
        void omitsAttachmentsSectionWithoutAttachments() throws IOException {
            String html = new FreemarkerHtmlRenderer().renderHtml(TestData.invoice(), List.of());

            assertThat(html).doesNotContain("Anlagen");
        }

        @Test
        void escapesSpecialCharactersAndStaysWellFormed() throws Exception {
            Customer example = TestData.customer();
            Customer customer = new Customer(example.id(), "Müller & Söhne <GmbH>", null,
                    new Address("Weg \"A\" 1", "54321", "Ort", "DE"), null, null, example.hourlyRate(),
                    example.paymentTermDays(), "Beratung & Entwicklung",
                    new References("Vertrag <A&B>", null, null, null), Map.of("ansprechpartner", "z. Hd. <Chef>"));

            String html = render(TestData.invoice(customer));

            assertThat(html)
                    .contains("Müller &amp; Söhne &lt;GmbH&gt;")
                    .contains("Beratung &amp; Entwicklung")
                    .contains("z. Hd. &lt;Chef&gt;")
                    .contains("Gemäß unserem Vertrag &lt;A&amp;B&gt; werden")
                    .doesNotContain("<GmbH>");
            assertWellFormedXhtml(html);
        }

        @Test
        void producesWellFormedXhtml() throws Exception {
            assertWellFormedXhtml(render(TestData.invoice()));
        }
    }

    /** The part of the built-in template for cancellations. */
    @Nested
    class Cancellation {

        private static String render(String template, Invoice invoice) throws IOException {
            return new FreemarkerHtmlRenderer(template == null ? null : Path.of(template), null)
                    .renderHtml(invoice, List.of());
        }

        @Test
        void isTitledStornorechnungAndCancelsTheOriginalCompletely() throws IOException {
            String html = render(null, TestData.cancellation());

            assertThat(html)
                    .contains("<title>Stornorechnung Nr. 310</title>")
                    .contains("<meta name=\"subject\" content=\"Stornorechnung Nr. 310\"/>")
                    .contains("<p class=\"title\">Stornorechnung Nr. 310</p>")
                    .contains("Rechnungsdatum: 01.12.2026")
                    .contains("Die Rechnung Nr. 302 vom 02.11.2026 wird hiermit vollständig storniert.")
                    .doesNotContain("in Rechnung gestellt")
                    .doesNotContain("Grund der Stornierung")
                    .contains("Wird mit der korrigierten Rechnung verrechnet.")
                    .doesNotContain("Vielen Dank für Ihren Auftrag!")
                    .doesNotContain("Anlagen")
                    .doesNotContain("Gutschrift");
        }

        @Test
        void showsQuantityAndAmountsWithAMinusSignButNotTheRate() throws IOException {
            String html = render(null, TestData.cancellation());

            assertThat(html)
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
            String html = render(null, TestData.cancellation("Falscher Stundensatz & Zeitraum"));

            assertThat(html).contains("Grund der Stornierung: Falscher Stundensatz &amp; Zeitraum");
            assertWellFormedXhtml(html);
        }

        @Test
        void anInvoiceIsStillTitledRechnung() throws IOException {
            String html = render(null, TestData.invoice());

            assertThat(html)
                    .contains("<title>Rechnung Nr. 302</title>")
                    .contains("<meta name=\"subject\" content=\"Rechnung Nr. 302\"/>")
                    .doesNotContain("Storn");
        }
    }

    @Nested
    class Logo {

        @Test
        void isOmittedWithoutLogo() throws IOException {
            assertThat(render(TestData.invoice())).doesNotContain("<img");
        }

        @Test
        void isReferencedAsFileUri() throws IOException {
            Path logo = Files.writeString(tempDir.resolve("logo.pdf"), "%PDF-1.7");

            String html = new FreemarkerHtmlRenderer(null, logo).renderHtml(TestData.invoice(), ATTACHMENTS);

            assertThat(html).contains("<img src=\"" + logo.toUri() + "\"");
        }

        @Test
        void mustExist() {
            assertThatThrownBy(() -> new FreemarkerHtmlRenderer(null, tempDir.resolve("missing.pdf")))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("logo not found");
        }

        @Test
        void mustBePdfPngOrJpeg() throws IOException {
            Path svg = Files.writeString(tempDir.resolve("logo.svg"), "<svg/>");
            Path png = Files.writeString(tempDir.resolve("logo.PNG"), "png");

            assertThatThrownBy(() -> new FreemarkerHtmlRenderer(null, svg))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("unsupported logo format");
            new FreemarkerHtmlRenderer(null, png); // upper case extension is fine
        }
    }

    @Nested
    class OwnTemplate {

        @Test
        void isUsedInsteadOfTheBuiltInOne() throws IOException {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"),
                    "<p>${invoice.number} ${customer.name} ${format.money(invoice.grossAmount)}"
                            + " ${customer.fields.kostenstelle!\"-\"}</p>");

            String html = new FreemarkerHtmlRenderer(template, null).renderHtml(TestData.invoice(), ATTACHMENTS);

            assertThat(html).isEqualTo("<p>302 Beispiel GmbH 4.239,38 € -</p>");
        }

        @Test
        void providesTheCurrency() throws IOException {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"), "<p>Alle Beträge in ${invoice.currency}</p>");
            Invoice inDkk = new InvoiceCalculator(TestData.seller(), DisplayFormat.defaults(), new PaymentNote(null), new CancellationNote(null),
                    Settings.DEFAULT_VAT_RATE, "DKK").calculate(TestData.request("37.5"), "302");

            assertThat(new FreemarkerHtmlRenderer(template, null).renderHtml(TestData.invoice(), ATTACHMENTS))
                    .isEqualTo("<p>Alle Beträge in EUR</p>");
            assertThat(new FreemarkerHtmlRenderer(template, null).renderHtml(inDkk, ATTACHMENTS))
                    .isEqualTo("<p>Alle Beträge in DKK</p>");
        }

        @Test
        void usesTheConfiguredFormats() throws IOException {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"),
                    "<p>${format.money(invoice.grossAmount)} ${format.hours(invoice.hours)}"
                            + " ${format.vatRate(invoice.vatRate)} ${format.date(invoice.invoiceDate)}"
                            + " ${format.shortDate(invoice.dueDate)} ${format.month(invoice.period.from)}</p>");
            DisplayFormat english = new DisplayFormat("MM/dd/yyyy", "M/d/yy", "yyyy-MM", "€#,##0.00", "#,##0.0#",
                    "0 %", ".", ",");

            String html = new FreemarkerHtmlRenderer(template, null, english).renderHtml(TestData.invoice(), ATTACHMENTS);

            assertThat(html).isEqualTo("<p>€4,239.38 37.5 19 % 11/02/2026 12/2/26 2026-10</p>");
        }

        @Test
        void printsNumbersWithoutHelperIndependentOfTheLocale() throws IOException {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"),
                    "<p>${invoice.hours} ${invoice.grossAmount} ${customer.paymentTermDays * 1000}</p>");
            Locale before = Locale.getDefault();
            Locale.setDefault(Locale.GERMANY);
            try {
                String html = new FreemarkerHtmlRenderer(template, null).renderHtml(TestData.invoice(), ATTACHMENTS);

                assertThat(html).isEqualTo("<p>37.5 4239.38 30000</p>");
            } finally {
                Locale.setDefault(before);
            }
        }

        @Test
        void reportsErrorsWithTemplateNameAndPosition() throws IOException {
            Path template = Files.writeString(tempDir.resolve("broken.ftlh"), "<p>\n${customer.nam}</p>");

            assertThatThrownBy(() -> new FreemarkerHtmlRenderer(template, null).renderHtml(TestData.invoice(), ATTACHMENTS))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("broken.ftlh")
                    .hasMessageContaining("customer.nam")
                    .hasMessageContaining("line 2");
        }

        @Test
        void cannotCreateJavaObjects() throws IOException {
            Path template = Files.writeString(tempDir.resolve("new.ftlh"),
                    "<#assign exec = \"freemarker.template.utility.Execute\"?new()>${exec(\"echo hacked\")}");

            assertThatThrownBy(() -> new FreemarkerHtmlRenderer(template, null).renderHtml(TestData.invoice(), ATTACHMENTS))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("new.ftlh")
                    .hasMessageContaining("freemarker.template.utility.Execute");
        }

        @Test
        void mustExist() {
            assertThatThrownBy(() -> new FreemarkerHtmlRenderer(tempDir.resolve("missing.ftlh"), null))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("template not found");
        }
    }
}
