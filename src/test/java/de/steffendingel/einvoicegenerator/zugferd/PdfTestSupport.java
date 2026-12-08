package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceBuilder;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;
import de.steffendingel.einvoicegenerator.api.TestData;
import de.steffendingel.einvoicegenerator.xml.XmlInvoiceCodec;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider;
import org.verapdf.pdfa.Foundries;
import org.verapdf.pdfa.PDFAParser;
import org.verapdf.pdfa.PDFAValidator;
import org.verapdf.pdfa.results.TestAssertion;
import org.verapdf.pdfa.results.ValidationResult;

/**
 * Helpers for the tests of the ZUGFeRD layer: the layer with the real XML layer, the checked-in example timesheet,
 * PDF/A check with veraPDF, text extraction and example logos.
 */
final class PdfTestSupport {

    /** The producer and creator of the PDFs in the tests. */
    static final String PRODUCER = "E-Invoice Generator (test)";

    /** The bank details of the configured seller: those of the example seller. */
    static final BankAccount BANK_ACCOUNT = BankAccount.of(TestData.seller());

    /** A one-page example timesheet, checked in because a newly created PDF differs on every run. */
    static final String TIMESHEET = "/timesheet/stundennachweis-2026-10.pdf";
    private static final String TIMESHEET_WITHOUT_TOTAL = "/timesheet/stundennachweis-2026-10-without-total.pdf";

    private static ZugferdInvoiceCodec codec;

    private PdfTestSupport() {
    }

    /** The ZUGFeRD layer with the built-in template, the default formats and the real XML layer. */
    static synchronized ZugferdInvoiceCodec codec() throws IOException {
        if (codec == null) {
            codec = new ZugferdInvoiceCodec(new XmlInvoiceCodec(),
                    ZugferdConfiguration.defaults(BANK_ACCOUNT, PRODUCER));
        }
        return codec;
    }

    /** The content of the checked-in example timesheet. */
    static byte[] timesheet() throws IOException {
        return resource(TIMESHEET);
    }

    /**
     * The checked-in example timesheet as it was before #127, without the total line: it is embedded in the older
     * golden files.
     */
    static byte[] timesheetWithoutTotal() throws IOException {
        return resource(TIMESHEET_WITHOUT_TOTAL);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = PdfTestSupport.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("test resource not found: " + name);
            }
            return in.readAllBytes();
        }
    }

    /** The example invoice of the test data with the example timesheet as its attachment. */
    static Invoice invoice() throws IOException {
        return withUsableAttachments(TestData.invoice());
    }

    /**
     * The invoice with the checked-in timesheet as the content of each attachment: the attachments of the test data
     * are not usable PDFs, but the layer appends their pages.
     */
    static Invoice withUsableAttachments(Invoice invoice) throws IOException {
        List<Attachment> attachments = new ArrayList<>();
        for (Attachment attachment : invoice.attachments()) {
            attachments.add(new Attachment(attachment.fileName(), attachment.description(), timesheet()));
        }
        return InvoiceBuilder.copyOf(invoice).attachments(attachments).build();
    }

    /** Writes the invoice as ZUGFeRD with {@link #codec()}. */
    static byte[] write(Invoice invoice) throws IOException, InvoiceValidationException {
        return codec().writeInvoice(new InvoiceWithFormat(invoice, InvoiceFormat.ZUGFERD));
    }

    /** Returns the failed PDF/A rules; empty if the PDF is compliant with the flavour it declares. */
    static List<String> pdfAProblems(byte[] pdf) throws Exception {
        VeraGreenfieldFoundryProvider.initialise();
        try (PDFAParser parser = Foundries.defaultInstance().createParser(new ByteArrayInputStream(pdf));
             PDFAValidator validator = Foundries.defaultInstance().createValidator(parser.getFlavour(), false)) {
            ValidationResult result = validator.validate(parser);
            if (!"3b".equals(result.getPDFAFlavour().getId())) {
                return List.of("not PDF/A-3b but " + result.getPDFAFlavour().getId());
            }
            return result.getTestAssertions().stream()
                    .filter(a -> a.getStatus() == TestAssertion.Status.FAILED)
                    .map(a -> a.getRuleId().getClause() + "-" + a.getRuleId().getTestNumber() + ": " + a.getMessage())
                    .distinct()
                    .toList();
        }
    }

    static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    /**
     * A small vector logo as PDF (example, not a real logo): a grey square (#b3b3b3, as the lines of the template) with
     * a green circle (#1aa02e, as the square in the footer) inside, with some space around the circle.
     */
    static Path writePdfLogo(Path file) throws IOException {
        float size = 60;
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(size, size));
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.setNonStrokingColor(0xb3 / 255f, 0xb3 / 255f, 0xb3 / 255f);
                content.addRect(0, 0, size, size);
                content.fill();
                content.setNonStrokingColor(0x1a / 255f, 0xa0 / 255f, 0x2e / 255f);
                addCircle(content, size / 2, size / 2, size * 0.32f);
                content.fill();
            }
            document.save(file.toFile());
        }
        return file;
    }

    /** A circle of four Bézier curves (the usual approximation, control points at 0.5523 of the radius). */
    private static void addCircle(PDPageContentStream content, float x, float y, float r) throws IOException {
        float k = 0.5523f * r;
        content.moveTo(x + r, y);
        content.curveTo(x + r, y + k, x + k, y + r, x, y + r);
        content.curveTo(x - k, y + r, x - r, y + k, x - r, y);
        content.curveTo(x - r, y - k, x - k, y - r, x, y - r);
        content.curveTo(x + k, y - r, x + r, y - k, x + r, y);
        content.closePath();
    }

    /** A PNG logo with transparency. */
    static Path writePngLogo(Path file) throws IOException {
        BufferedImage image = new BufferedImage(120, 120, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(166, 166, 166));
        g.fillRect(0, 60, 58, 58);
        g.setColor(new Color(26, 160, 46));
        g.fillRect(62, 0, 58, 58);
        g.dispose();
        ImageIO.write(image, "png", file.toFile());
        return file;
    }
}
