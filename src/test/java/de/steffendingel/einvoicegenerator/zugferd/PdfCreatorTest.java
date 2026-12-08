package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.BANK_ACCOUNT;
import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.pdfAProblems;
import static de.steffendingel.einvoicegenerator.zugferd.PdfTestSupport.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Buyer;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Step 2 of writing a ZUGFeRD invoice: render, check the text, append the attachments, check PDF/A-3b. */
class PdfCreatorTest {

    private static PdfCreator creator;
    private static byte[] examplePdf;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void renderExample() throws Exception {
        creator = new PdfCreator(Images.load(null, null), DisplayFormat.defaults());
        examplePdf = creator.render(html(TestData.invoice()));
    }

    private static String html(Invoice invoice) throws IOException, InvoiceValidationException {
        return new HtmlCreator(null, null, DisplayFormat.defaults(), BANK_ACCOUNT).create(invoice);
    }

    private static String html(String fontFamily, String body) {
        return "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Test</title><style>body { font-family: "
                + fontFamily + "; }</style></head><body>" + body + "</body></html>";
    }

    private static Attachment attachment(String fileName, byte[] content) {
        return new Attachment(fileName, "Nachweis", content);
    }

    private static Invoice withAttachments(byte[]... contents) {
        List<Attachment> attachments = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            attachments.add(attachment("nachweis-" + (i + 1) + ".pdf", contents[i]));
        }
        return InvoiceBuilder.copyOf(TestData.invoice()).attachments(attachments).build();
    }

    private static String pageText(PDDocument document, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(document);
    }

    @Nested
    class Create {

        @Test
        void createsAPdfA3bWithTheAttachedPages() throws Exception {
            Invoice invoice = withAttachments(TimesheetPdfs.plain(2));

            byte[] pdf = creator.create(invoice, html(invoice));

            assertThat(pdfAProblems(pdf)).isEmpty();
            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(document.getNumberOfPages()).isEqualTo(3);
            }
        }

        @Test
        void createsACancellation() throws Exception {
            byte[] pdf = creator.create(TestData.cancellation(), html(TestData.cancellation()));

            assertThat(text(pdf)).contains("Stornorechnung Nr. 310").contains("Rechnung Nr. 302")
                    .contains("-4.239,38 €")
                    .contains("IBAN: DE89 3704 0044 0532 0130 00");
        }

        @Test
        void reportsMissingTextsAndPdfAProblemsTogether() throws Exception {
            Invoice invoice = withAttachments(TimesheetPdfs.withFont(TimesheetPdfs.Font.NOT_EMBEDDED));
            String withoutTotal = html(invoice).replace("4.239,38 €", "");

            assertThatThrownBy(() -> creator.create(invoice, withoutTotal))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("missing text in the PDF: \"4.239,38 €\"\nnot PDF/A-3b: rule ")
                    .hasMessageNotContaining(PdfCreator.CANCELLATION_HINT);
        }

        @Test
        void givesAHintIfACancellationLooksLikeAnInvoice() throws Exception {
            // A template without the part for cancellations shows neither the original number nor the minus sign
            Invoice cancellation = TestData.cancellation();
            String asInvoice = html(InvoiceBuilder.copyOf(TestData.invoice()).invoiceNumber("310").build());

            assertThatThrownBy(() -> creator.create(cancellation, asInvoice))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("missing text in the PDF: \"302\"\nmissing text in the PDF: \"-4.239,38 €\"\n"
                            + PdfCreator.CANCELLATION_HINT);
        }

        @Test
        void rejectsAnUnusableAttachment() throws Exception {
            Invoice invoice = withAttachments(TimesheetPdfs.passwordProtected());

            assertThatThrownBy(() -> creator.create(invoice, html(invoice)))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("nachweis-1.pdf is password-protected");
        }

        @Test
        void expectsNumberAndTotalFormattedLikeTheTemplate() {
            assertThat(creator.expectedTexts(TestData.invoice())).containsExactly("302", "4.239,38 €");
            assertThat(creator.expectedTexts(TestData.cancellation())).containsExactly("310", "302", "-4.239,38 €");
            Invoice replacement = InvoiceBuilder.copyOf(TestData.invoice())
                    .precedingInvoice(new PrecedingInvoice("301", LocalDate.of(2026, 11, 2)))
                    .note("Diese Rechnung ersetzt Rechnung 301.").build();
            assertThat(creator.expectedTexts(replacement)).containsExactly("302", "301", "4.239,38 €");
        }
    }

    @Nested
    class Render {

        @Test
        void isPdfA3b() throws Exception {
            assertThat(pdfAProblems(examplePdf)).isEmpty();
            assertThat(creator.checkPdfA(examplePdf)).isEmpty();
        }

        @Test
        void containsTheInvoiceText() throws IOException {
            assertThat(text(examplePdf))
                    .contains("Rechnung Nr. 302")
                    .contains("4.239,38 €")
                    .contains("Max Mustermann")
                    .contains("10/2026"); // "Tätigkeitsbericht" is extracted without its ligature "ti"
        }

        @Test
        void fitsOnOnePageWithAllReferences() throws IOException {
            assertThat(TestData.invoice().references()).hasNoNullFieldsOrProperties();
            assertThat(text(examplePdf)).contains("Lieferantennummer: 70001234");
            try (PDDocument document = Loader.loadPDF(examplePdf)) {
                assertThat(document.getNumberOfPages()).isEqualTo(1);
            }
        }

        /**
         * DIN 5008 form B, so that the recipient fits the window of a window envelope: the recipient in the address
         * zone (from 62.7 mm to 90 mm from the top, text from 25 mm to 105 mm from the left), the information block
         * aligned with the top of the recipient, right-aligned within the zone from 125 mm from the left, the
         * letterhead right-aligned at the top page margin of 17 mm, the title below the address field, the
         * attachments below the text and the footer 12 mm above the bottom edge of the page.
         */
        @Test
        void placesRecipientAndInformationBlockAsInDin5008FormB() throws IOException {
            List<TextLine> lines = TextLine.of(examplePdf);

            // recipient and information block share their baselines, so they are read separately
            List<TextLine> recipient = TextLine.find(TextLine.of(examplePdf, 0, 105), "Beispiel GmbH", "Erika Musterfrau",
                    "Beispielweg 2", "54321 Beispielstadt");
            assertThat(recipient).hasSize(4).allSatisfy(line -> {
                assertThat(line.left()).isCloseTo(25, within(0.5));
                assertThat(line.right()).isLessThan(105);
                assertThat(line.top()).isBetween(62.7, 90.0);
                assertThat(line.baseline()).isBetween(62.7, 90.0);
            });
            assertThat(recipient.get(0).top()).isLessThan(62.7 + 3);
            assertThat(recipient).isSortedAccordingTo(Comparator.comparingDouble(TextLine::baseline));

            List<TextLine> information = TextLine.find(TextLine.of(examplePdf, 105, 210), "Bestellnummer: 4500012345",
                    "Referenz: ABC-123", "Lieferantennummer: 70001234", "Rechnungsdatum: 02.11.2026");
            assertThat(information).hasSize(4).allSatisfy(line -> {
                assertThat(line.left()).isGreaterThanOrEqualTo(125);
                assertThat(line.right()).isLessThanOrEqualTo(190 + 0.5);
            });
            assertThat(information).extracting(TextLine::left).containsOnly(information.get(0).left());
            assertThat(information.stream().mapToDouble(TextLine::right).max().orElseThrow()).isCloseTo(190,
                    within(0.5));
            // first lines on the same baseline as the recipient
            assertThat(information.get(0).baseline()).isCloseTo(recipient.get(0).baseline(), within(0.1));

            // the letterhead at the top page margin, right-aligned independently of the information block
            assertThat(TextLine.find(lines, "Max Mustermann").top()).isBetween(17.0, 17.0 + 3);
            assertThat(TextLine.find(lines, "Freiberuflicher Beispiel-Berater").right()).isCloseTo(190, within(0.5));

            TextLine title = TextLine.find(lines, "Rechnung Nr. 302");
            assertThat(title.top()).isGreaterThan(100).isLessThan(108);
            assertThat(title.left()).isCloseTo(25, within(0.5));

            // the attachments below the thanks (the line before), after one empty line (12 pt x 1.4 = 5.9 mm) more
            // than the space before the payment terms
            TextLine attachments = TextLine.find(lines, "Anlagen");
            assertThat(attachments.left()).isCloseTo(25, within(0.5));
            TextLine thanks = lines.get(lines.indexOf(attachments) - 1);
            assertThat(attachments.top() - thanks.baseline()).isGreaterThan(13);

            // the last line of the footer ends about 12 mm above the bottom edge (line box of 10 pt x 1.4)
            TextLine lastFooterLine = TextLine.find(lines, "12345 Musterstadt max@example.com IBAN: DE89 3704 0044 0532 0130 00");
            assertThat(lastFooterLine.baseline()).isBetween(297 - 12 - 2.5, 297 - 12 - 0.5);

            // the blocks of the footer, each as wide as its longest line, with equal gaps between them
            List<TextLine> sender = TextLine.find(TextLine.of(examplePdf, 0, 65), "Max Mustermann", "Musterstraße 1",
                    "12345 Musterstadt");
            List<TextLine> contact = TextLine.find(TextLine.of(examplePdf, 65, 120), "Tel.: +49 000 0000000",
                    "Mobil: +49 000 1111111", "max@example.com");
            List<TextLine> bank = TextLine.find(TextLine.of(examplePdf, 120, 210), "USt-IdNr.: DE123456789",
                    "IBAN: DE89 3704 0044 0532 0130 00");
            double firstGap = contact.get(0).left() - sender.stream().mapToDouble(TextLine::right).max().orElseThrow();
            double secondGap = bank.get(0).left() - contact.stream().mapToDouble(TextLine::right).max().orElseThrow();
            assertThat(sender.get(0).left()).isCloseTo(25, within(0.5));
            assertThat(firstGap).isGreaterThan(10).isCloseTo(secondGap, within(0.3));
        }

        @Test
        void continuesALongInvoiceOnTheNextPageWithTheFooterOnEveryPage() throws Exception {
            Invoice cancellation = TestData.cancellation("Begründung. ".repeat(800));
            byte[] pdf = creator.render(html(cancellation));

            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(document.getNumberOfPages()).isGreaterThan(1);
                for (int page = 1; page <= document.getNumberOfPages(); page++) {
                    assertThat(pageText(document, page)).contains("USt-IdNr.: DE123456789");
                }
                assertThat(pageText(document, document.getNumberOfPages())).contains("-4.239,38 €");
            }
        }

        @Test
        void embedsOnlyCarlito() throws IOException {
            try (PDDocument document = Loader.loadPDF(examplePdf)) {
                PDPage page = document.getPage(0);
                List<PDFont> fonts = new ArrayList<>();
                for (COSName name : page.getResources().getFontNames()) {
                    fonts.add(page.getResources().getFont(name));
                }
                assertThat(fonts).isNotEmpty().allSatisfy(font -> {
                    assertThat(font.isEmbedded()).isTrue();
                    assertThat(font.getName()).contains("Carlito");
                });
            }
        }

        @Test
        void takesTitleAuthorAndSubjectFromTheHtml() throws IOException {
            try (PDDocument document = Loader.loadPDF(examplePdf)) {
                assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Rechnung Nr. 302");
                assertThat(document.getDocumentInformation().getAuthor()).isEqualTo("Max Mustermann");
                assertThat(document.getDocumentInformation().getSubject()).isEqualTo("Rechnung Nr. 302");
            }
        }

        @Test
        void rejectsXhtmlThatIsNotWellFormed() {
            assertThatThrownBy(() -> creator.render("<html><body><p>open</body></html>"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("cannot convert the XHTML of the template to PDF: ");
        }
    }

    @Nested
    class Fonts {

        @ParameterizedTest(name = "font-family: {0}")
        @ValueSource(strings = {"'Carlito'", "'Calibri'", "sans-serif", "'Calibri', sans-serif"})
        void rendersTextForTheRegisteredFamilies(String family) throws Exception {
            byte[] pdf = creator.render(html(family, "<p>Rechnung Nr. 302</p>"));

            assertThat(text(pdf)).contains("Rechnung Nr. 302");
        }

        @Test
        void dropsTextInOtherFamiliesWhichTheTextCheckDetects() throws Exception {
            // Documents why the text check exists: no error, just no text
            byte[] pdf = creator.render(html("'Arial'", "<p>Rechnung Nr. 302</p>"));

            assertThat(text(pdf)).isBlank();
            assertThat(creator.checkText(pdf, List.of("302"))).singleElement().asString().contains("font");
        }

        @Test
        void supportsSpecialCharacters() throws Exception {
            Invoice invoice = InvoiceBuilder.copyOf(TestData.invoice())
                    .buyer(new Buyer("Müller & Söhne – Łódź „Test“", new Address("Weg 1", "54321", "Ort", "DE"),
                            "K-1", null, null))
                    .build();

            assertThat(text(creator.render(html(invoice)))).contains("Müller & Söhne – Łódź „Test“");
        }

        @Test
        void missingFontFileIsReportedAtConstruction() {
            assertThatThrownBy(() -> new PdfCreator("/no-fonts-here/", Images.load(null, null),
                    DisplayFormat.defaults()))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("font not found")
                    .hasMessageContaining("Carlito-Regular.ttf");
        }
    }

    /** The images the template can use: the logo and the images in the directory of an own template. */
    @Nested
    class Images_ {

        private PdfCreator creatorWith(Images images) throws IOException {
            return new PdfCreator(images, DisplayFormat.defaults());
        }

        private byte[] renderWithLogo(Path logo) throws Exception {
            Images images = Images.load(null, logo);
            return creatorWith(images).render(new HtmlCreator(null, images.logoUri(), DisplayFormat.defaults(),
                    BANK_ACCOUNT)
                    .create(TestData.invoice()));
        }

        @Test
        void pdfLogoStaysVectorAndCompliant() throws Exception {
            byte[] pdf = renderWithLogo(PdfTestSupport.writePdfLogo(tempDir.resolve("logo.pdf")));

            assertThat(pdfAProblems(pdf)).isEmpty();
            assertThat(rasterImages(pdf)).isZero();
            assertThat(pdf.length).isGreaterThan(examplePdf.length);
        }

        @Test
        void pngLogoWithTransparencyIsCompliant() throws Exception {
            byte[] pdf = renderWithLogo(PdfTestSupport.writePngLogo(tempDir.resolve("logo.png")));

            assertThat(pdfAProblems(pdf)).isEmpty();
            assertThat(rasterImages(pdf)).isEqualTo(1);
        }

        @Test
        void theLogoIsReadAtConstruction() throws Exception {
            Path logo = PdfTestSupport.writePngLogo(tempDir.resolve("logo.png"));
            Images images = Images.load(null, logo);
            String xhtml = new HtmlCreator(null, images.logoUri(), DisplayFormat.defaults(), BANK_ACCOUNT)
                    .create(TestData.invoice());
            Files.delete(logo);

            assertThat(rasterImages(creatorWith(images).render(xhtml))).isEqualTo(1);
        }

        @Test
        void relativeImagesInTheDirectoryOfTheTemplateCanBeUsed() throws Exception {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"), "<p/>");
            PdfTestSupport.writePngLogo(tempDir.resolve("signature.png"));
            PdfTestSupport.writePdfLogo(tempDir.resolve("stamp.PDF"));

            byte[] pdf = creatorWith(Images.load(template, null)).render(html("'Carlito'",
                    "<p>Gruß</p><img src=\"signature.png\" style=\"height: 1cm\"/>"
                            + "<img src=\"stamp.PDF\" style=\"height: 1cm\"/>"));

            assertThat(rasterImages(pdf)).isEqualTo(1);
            assertThat(pdfAProblems(pdf)).isEmpty();
        }

        @Test
        void dataUrisCanBeUsed() throws Exception {
            Path png = PdfTestSupport.writePngLogo(tempDir.resolve("image.png"));
            String uri = "data:image/png;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(png));

            byte[] pdf = creator.render(html("'Carlito'", "<p>Gruß</p><img src=\"" + uri + "\"/>"));

            assertThat(rasterImages(pdf)).isEqualTo(1);
        }

        @Test
        void otherFilesAreRejected() throws Exception {
            Path template = Files.writeString(tempDir.resolve("own.ftlh"), "<p/>");
            Path sub = Files.createDirectories(tempDir.resolve("sub"));
            PdfTestSupport.writePngLogo(sub.resolve("deep.png"));
            Files.writeString(tempDir.resolve("style.css"), "p { color: red; }");
            Images images = Images.load(template, null);

            assertThatThrownBy(() -> creatorWith(images).render(html("'Carlito'",
                    "<p>Gruß</p><img src=\"sub/deep.png\"/><img src=\"missing.png\"/>")))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("the template uses resources that are not available: ")
                    .hasMessageContaining("deep.png")
                    .hasMessageContaining("missing.png")
                    .hasMessageContaining("Only the logo and the images");
            assertThatThrownBy(() -> creatorWith(images).render(
                    "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>T</title>"
                            + "<link rel=\"stylesheet\" href=\"style.css\"/></head><body><p>Gruß</p></body></html>"))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("style.css");
        }

        @Test
        void imagesOutsideTheTemplateDirectoryAreRejected() throws Exception {
            Path png = PdfTestSupport.writePngLogo(tempDir.resolve("outside.png"));

            assertThatThrownBy(() -> creator.render(html("'Carlito'", "<img src=\"" + png.toUri() + "\"/>")))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("outside.png");
        }

        @Test
        void urlsAreRejected() {
            assertThatThrownBy(() -> creator.render(html("'Carlito'",
                    "<img src=\"https://example.com/logo.png\"/>")))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageContaining("https://example.com/logo.png");
        }

        @Test
        void theLogoMustExistAndHaveASupportedFormat() throws IOException {
            Path svg = Files.writeString(tempDir.resolve("logo.svg"), "<svg/>");
            Path upperCase = PdfTestSupport.writePngLogo(tempDir.resolve("logo.PNG"));

            assertThatThrownBy(() -> Images.load(null, tempDir.resolve("missing.pdf")))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("logo not found");
            assertThatThrownBy(() -> Images.load(null, svg))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("unsupported logo format");
            assertThat(Images.load(null, upperCase).logoUri()).isEqualTo(upperCase.toUri().toString());
        }

        private static int rasterImages(byte[] pdf) throws IOException {
            int count = 0;
            try (PDDocument document = Loader.loadPDF(pdf)) {
                for (COSName name : document.getPage(0).getResources().getXObjectNames()) {
                    PDXObject object = document.getPage(0).getResources().getXObject(name);
                    if (object instanceof PDImageXObject) {
                        count++;
                    }
                }
            }
            return count;
        }
    }

    @Nested
    class CheckText {

        @Test
        void findsTextThatWrapsAcrossLines() {
            // "Beratungs- und Entwicklungsleistungen" is split over two lines in the table
            assertThat(creator.checkText(examplePdf, List.of("Rechnung Nr. 302", "4.239,38 €",
                    "Beratungs- und Entwicklungsleistungen"))).isEmpty();
        }

        @Test
        void reportsEveryMissingText() {
            assertThat(creator.checkText(examplePdf, List.of("Rechnung Nr. 302", "Rechnung Nr. 999", "1,00 €")))
                    .containsExactly("missing text in the PDF: \"Rechnung Nr. 999\"",
                            "missing text in the PDF: \"1,00 €\"");
        }

        @Test
        void reportsAPdfWithoutTextClearly() throws IOException {
            assertThat(creator.checkText(emptyPdf(), List.of("Rechnung Nr. 302")))
                    .containsExactly("the PDF contains no text at all. Does the template use a font that is not"
                            + " available?");
        }

        private static byte[] emptyPdf() throws IOException {
            try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                document.addPage(new PDPage());
                document.save(out);
                return out.toByteArray();
            }
        }
    }

    @Nested
    class Append {

        @Test
        void appendsAllPagesInOrder() throws Exception {
            byte[] merged = creator.append(examplePdf, List.of(attachment("a.pdf", TimesheetPdfs.plain(2)),
                    attachment("b.pdf", TimesheetPdfs.plain(1))));

            try (PDDocument document = Loader.loadPDF(merged)) {
                assertThat(document.getNumberOfPages()).isEqualTo(4);
                assertThat(pageText(document, 1)).contains("Rechnung Nr. 302");
                assertThat(pageText(document, 2)).contains("Seite 1");
                assertThat(pageText(document, 3)).contains("Seite 2");
                assertThat(pageText(document, 4)).contains("Seite 1");
            }
        }

        @Test
        void keepsMetadataAndColorProfileOfTheInvoice() throws Exception {
            byte[] merged = creator.append(examplePdf, List.of(attachment("a.pdf", TimesheetPdfs.plain(1))));

            try (PDDocument document = Loader.loadPDF(merged)) {
                assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Rechnung Nr. 302");
                assertThat(document.getDocumentCatalog().getMetadata()).isNotNull();
                assertThat(document.getDocumentCatalog().getOutputIntents()).hasSize(1);
            }
        }

        @Test
        void keepsPageSizeAndOrientation() throws Exception {
            byte[] merged = creator.append(examplePdf, List.of(attachment("a.pdf", TimesheetPdfs.landscape())));

            try (PDDocument document = Loader.loadPDF(merged)) {
                PDRectangle invoicePage = document.getPage(0).getMediaBox();
                PDRectangle timesheetPage = document.getPage(1).getMediaBox();
                assertThat(invoicePage.getHeight()).isGreaterThan(invoicePage.getWidth());
                assertThat(timesheetPage.getWidth()).isGreaterThan(timesheetPage.getHeight());
            }
        }

        @Test
        void returnsTheInvoiceUnchangedWithoutAttachments() throws Exception {
            assertThat(creator.append(examplePdf, List.of())).isEqualTo(examplePdf);
        }

        @Test
        void rejectsPasswordProtectedAttachments() throws IOException {
            List<Attachment> attachments = List.of(attachment("geheim.pdf", TimesheetPdfs.passwordProtected()));

            assertThatThrownBy(() -> creator.append(examplePdf, attachments))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessage("the attachment geheim.pdf is password-protected; export it without a password");
        }

        @Test
        void rejectsDamagedAttachments() throws IOException {
            List<Attachment> attachments = List.of(attachment("a.pdf", TimesheetPdfs.plain(1)),
                    attachment("kaputt.pdf", "%PDF-1.7 this is not a PDF".getBytes()));

            assertThatThrownBy(() -> creator.append(examplePdf, attachments))
                    .isInstanceOf(InvoiceValidationException.class)
                    .hasMessageStartingWith("the attachment kaputt.pdf is not a readable PDF: ");
        }
    }

    @Nested
    class CheckPdfA {

        private List<String> checkWith(byte[] timesheet) throws InvoiceValidationException {
            return creator.checkPdfA(creator.append(examplePdf, List.of(attachment("a.pdf", timesheet))));
        }

        @Test
        void acceptsAPlainPdfWithEmbeddedFontsLikeAnExcelExport() throws Exception {
            assertThat(checkWith(TimesheetPdfs.plain(2))).isEmpty();
        }

        @Test
        void acceptsATimesheetThatIsAlreadyPdfA() throws Exception {
            byte[] pdfATimesheet = creator.render(html("'Carlito'", "<p>Stundennachweis 10/2026</p>"));

            assertThat(checkWith(pdfATimesheet)).isEmpty();
        }

        @Test
        void acceptsLandscapePages() throws Exception {
            assertThat(checkWith(TimesheetPdfs.landscape())).isEmpty();
        }

        @Test
        void acceptsTheCheckedInTimesheet() throws Exception {
            assertThat(checkWith(PdfTestSupport.timesheet())).isEmpty();
        }

        @Test
        void rejectsFontsThatAreNotEmbedded() throws Exception {
            assertThat(checkWith(TimesheetPdfs.withFont(TimesheetPdfs.Font.NOT_EMBEDDED)))
                    .isNotEmpty()
                    .allSatisfy(problem -> assertThat(problem).startsWith("not PDF/A-3b: rule "))
                    .anySatisfy(problem -> assertThat(problem).containsIgnoringCase("embedded"));
        }

        @Test
        void rejectsCmykColors() throws Exception {
            assertThat(checkWith(TimesheetPdfs.withColor(TimesheetPdfs.Color.CMYK)))
                    .anySatisfy(problem -> assertThat(problem).contains("DeviceCMYK"));
        }

        @Test
        void rejectsAPlainPdfOnItsOwn() throws Exception {
            // Without the invoice there is no metadata (PDF/A identification) and no output intent
            assertThat(creator.checkPdfA(TimesheetPdfs.plain(1)))
                    .anySatisfy(problem -> assertThat(problem).contains("Metadata"))
                    .anySatisfy(problem -> assertThat(problem).contains("OutputIntent"));
        }

        @Test
        void reportsUnreadableInput() {
            assertThatThrownBy(() -> creator.checkPdfA("not a pdf".getBytes()))
                    .isInstanceOf(InvoiceValidationException.class);
        }
    }
}
