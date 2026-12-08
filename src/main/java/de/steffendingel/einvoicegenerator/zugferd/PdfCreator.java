package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.Attachment;
import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import com.openhtmltopdf.extend.FSStream;
import com.openhtmltopdf.extend.FSStreamFactory;
import com.openhtmltopdf.outputdevice.helper.BaseRendererBuilder.FontStyle;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceControlPriority;
import com.openhtmltopdf.outputdevice.helper.ExternalResourceType;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder.PdfAConformance;
import com.openhtmltopdf.swing.NaiveUserAgent;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.verapdf.core.EncryptedPdfException;
import org.verapdf.core.ModelParsingException;
import org.verapdf.core.ValidationException;
import org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider;
import org.verapdf.pdfa.Foundries;
import org.verapdf.pdfa.PDFAParser;
import org.verapdf.pdfa.PDFAValidator;
import org.verapdf.pdfa.flavours.PDFAFlavour;
import org.verapdf.pdfa.results.TestAssertion;
import org.verapdf.pdfa.results.ValidationResult;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Step 2 of writing a ZUGFeRD invoice: creates the PDF/A-3b document from the XHTML and the attachments. Four parts,
 * each a method of its own so that it can be tested directly:
 * <ol>
 *   <li><b>Render</b> the XHTML with openhtmltopdf as PDF/A-3b with the embedded font Carlito and an sRGB color
 *       profile.</li>
 *   <li><b>Read the text back</b> with PDFBox and look for the invoice number and the gross amount (for a
 *       cancellation also the number of the cancelled invoice), formatted with the {@link DisplayFormat}: in PDF/A
 *       mode, openhtmltopdf silently drops text in a font family that is not registered, and veraPDF still reports
 *       the empty page as compliant.</li>
 *   <li><b>Append</b> the pages of the attachments with PDFBox, one by one, so only the page content is copied:
 *       metadata and output intent of the invoice apply to the whole document.</li>
 *   <li><b>Check PDF/A-3b</b> with veraPDF, always against PDF/A-3b, not against the level the file declares.</li>
 * </ol>
 *
 * <p>Fonts: Carlito is registered as "Carlito", "Calibri" (it is metric-compatible) and the generic "sans-serif";
 * other families are not available. The fonts are read when the layer is created.
 *
 * <p>Resources: the rendering reads no files and no URLs. Images come only from {@link Images}, which were read
 * when the layer was created; data URIs are allowed. Any other resource (another file, a URL, a style sheet) is an
 * error, because openhtmltopdf would otherwise leave it out silently.
 */
final class PdfCreator {

    static final String DEFAULT_FONT_DIRECTORY = "/fonts/";

    /**
     * Family names under which Carlito is registered. openhtmltopdf maps the generic CSS family "sans-serif" to
     * "SansSerif" internally, so that is the name to register.
     */
    static final List<String> FONT_FAMILIES = List.of("Carlito", "Calibri", "SansSerif");

    private static final PDFAFlavour FLAVOUR = PDFAFlavour.PDFA_3_B;

    /** More problems are not helpful for the user; the first ones show the cause. */
    private static final int MAX_PDF_A_PROBLEMS = 20;

    static final String CANCELLATION_HINT = "A cancellation must show the number of the cancelled invoice and the"
            + " negative amounts. Does the template have a part for cancellations (<#if invoice.cancellation>, see"
            + " the built-in template)?";

    static final String REPLACEMENT_HINT = "An invoice that replaces a cancelled invoice must show the note about it"
            + " with the number of the replaced invoice. Does the template show ${invoice.note} for a replacement"
            + " (<#if invoice.precedingInvoice??>, see the built-in template)?";

    static {
        VeraGreenfieldFoundryProvider.initialise();
    }

    private record FontFile(String file, int weight, FontStyle style) {}

    private static final List<FontFile> FONT_FILES = List.of(
            new FontFile("Carlito-Regular.ttf", 400, FontStyle.NORMAL),
            new FontFile("Carlito-Bold.ttf", 700, FontStyle.NORMAL),
            new FontFile("Carlito-Italic.ttf", 400, FontStyle.ITALIC),
            new FontFile("Carlito-BoldItalic.ttf", 700, FontStyle.ITALIC));

    private final Map<FontFile, byte[]> fonts = new LinkedHashMap<>();
    private final byte[] colorProfile = ICC_Profile.getInstance(ColorSpace.CS_sRGB).getData();
    private final Images images;
    private final DisplayFormat format;

    /**
     * @param images the images the template can use
     * @param format the formats of the template, for the texts that are expected in the PDF
     * @throws IOException if a font file is missing; checked here so that the problem shows up at start-up and not
     *                     as an empty invoice
     */
    PdfCreator(Images images, DisplayFormat format) throws IOException {
        this(DEFAULT_FONT_DIRECTORY, images, format);
    }

    /** With the fonts from another classpath directory (for tests). */
    PdfCreator(String fontDirectory, Images images, DisplayFormat format) throws IOException {
        this.images = Objects.requireNonNull(images, "images must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        for (FontFile font : FONT_FILES) {
            String resource = fontDirectory + font.file();
            try (InputStream in = PdfCreator.class.getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IOException("font not found: " + resource);
                }
                fonts.put(font, in.readAllBytes());
            }
        }
    }

    /**
     * Renders the XHTML, checks its text, appends the attachments and checks PDF/A-3b.
     *
     * @param invoice the invoice, for the expected texts and the attachments
     * @param xhtml   the filled template
     * @return the PDF/A-3b document with the pages of the attachments
     * @throws InvoiceValidationException with all findings of the text check and the PDF/A check, one per line, or
     *                                    if the XHTML cannot be rendered or an attachment is not a usable PDF
     */
    byte[] create(Invoice invoice, String xhtml) throws InvoiceValidationException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        byte[] rendered = render(xhtml);
        List<String> findings = new ArrayList<>(checkText(rendered, expectedTexts(invoice)));
        if (!findings.isEmpty() && invoice.isCancellation()) {
            findings.add(CANCELLATION_HINT);
        } else if (!findings.isEmpty() && invoice.precedingInvoice() != null) {
            findings.add(REPLACEMENT_HINT);
        }
        byte[] merged = append(rendered, invoice.attachments());
        findings.addAll(checkPdfA(merged));
        if (!findings.isEmpty()) {
            throw new InvoiceValidationException(String.join("\n", findings));
        }
        return merged;
    }

    /**
     * Texts that must be in the rendered PDF, formatted like in the template: the number and the gross amount, for a
     * cancellation (the gross amount is negative) and a replacement invoice also the number of the preceding
     * invoice.
     */
    List<String> expectedTexts(Invoice invoice) {
        String gross = format.money(invoice.totals().grossAmount());
        return invoice.precedingInvoice() != null
                ? List.of(invoice.invoiceNumber(), invoice.precedingInvoice().invoiceNumber(), gross)
                : List.of(invoice.invoiceNumber(), gross);
    }

    /**
     * Renders XHTML as a PDF/A-3b document with embedded fonts.
     *
     * @throws InvoiceValidationException if the XHTML is not well-formed or uses a resource that is not available
     */
    byte[] render(String xhtml) throws InvoiceValidationException {
        Objects.requireNonNull(xhtml, "xhtml must not be null");
        Set<String> rejected = new LinkedHashSet<>();
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        PdfRendererBuilder builder = new PdfRendererBuilder()
                .usePdfAConformance(PdfAConformance.PDFA_3_B)
                .useColorProfile(colorProfile)
                .withHtmlContent(xhtml, images.baseUri())
                .useUriResolver((base, uri) -> {
                    String resolved = new NaiveUserAgent.DefaultUriResolver().resolveURI(base, uri);
                    if (resolved == null) {
                        rejected.add(uri);
                    }
                    return resolved;
                })
                // Files come from memory only; other protocols are not allowed by the access control below
                .useProtocolsStreamImplementation(new ImageStreamFactory(), "file")
                .useExternalResourceAccessControl((uri, type) -> {
                    if (isAllowed(uri, type)) {
                        return true;
                    }
                    rejected.add(uri);
                    return false;
                }, ExternalResourceControlPriority.RUN_AFTER_RESOLVING_URI)
                .toStream(pdf);
        for (Map.Entry<FontFile, byte[]> font : fonts.entrySet()) {
            byte[] data = font.getValue();
            for (String family : FONT_FAMILIES) {
                builder.useFont(() -> new ByteArrayInputStream(data), family,
                        font.getKey().weight(), font.getKey().style(), true);
            }
        }
        try {
            builder.run();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            // e.g. XHTML that is not well-formed
            throw new InvoiceValidationException("cannot convert the XHTML of the template to PDF: " + e.getMessage(),
                    e);
        }
        if (!rejected.isEmpty()) {
            throw new InvoiceValidationException("the template uses resources that are not available: "
                    + String.join(", ", rejected) + ". Only the logo and the images (PDF, PNG, JPEG) in the directory"
                    + " of the template can be used.");
        }
        return pdf.toByteArray();
    }

    private boolean isAllowed(String uri, ExternalResourceType type) {
        if (type == null || type == ExternalResourceType.FILE_EMBED) {
            return false;
        }
        return uri.startsWith("data:") || images.get(uri).isPresent();
    }

    /** Serves the images read when the layer was created; never reads a file. */
    private final class ImageStreamFactory implements FSStreamFactory {

        @Override
        public FSStream getUrl(String uri) {
            Optional<byte[]> image = images.get(uri);
            return new FSStream() {
                @Override
                public InputStream getStream() {
                    return image.map(ByteArrayInputStream::new).orElse(null);
                }

                @Override
                public Reader getReader() {
                    return image.map(content -> new InputStreamReader(new ByteArrayInputStream(content),
                            StandardCharsets.UTF_8)).orElse(null);
                }
            };
        }
    }

    /**
     * Extracts the text of the PDF and looks for the expected texts. Whitespace is normalized on both sides (line
     * breaks, non-breaking spaces, multiple spaces), so a text that wraps across lines in the PDF is still found.
     *
     * @return the findings: every missing text, or that the PDF has no text at all; empty if all are found
     */
    List<String> checkText(byte[] pdf, List<String> expectedTexts) {
        Objects.requireNonNull(pdf, "pdf must not be null");
        Objects.requireNonNull(expectedTexts, "expectedTexts must not be null");
        String text;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            text = normalize(new PDFTextStripper().getText(document));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the text of the rendered PDF", e);
        }
        if (text.isEmpty()) {
            return List.of("the PDF contains no text at all. Does the template use a font that is not available?");
        }
        return expectedTexts.stream()
                .filter(expected -> !text.contains(normalize(expected)))
                .map(expected -> "missing text in the PDF: \"" + expected + "\"")
                .toList();
    }

    private static String normalize(String text) {
        return text.replace(' ', ' ').replaceAll("\\s+", " ").trim();
    }

    /**
     * Appends all pages of the attachments, in the given order. Metadata and output intent (color profile) of the
     * invoice are kept for the whole document; those of the attachments are dropped. Pages keep their size and
     * orientation.
     *
     * @throws InvoiceValidationException if an attachment is not a readable PDF, e.g. damaged or password-protected
     */
    byte[] append(byte[] pdf, List<Attachment> attachments) throws InvoiceValidationException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        Objects.requireNonNull(attachments, "attachments must not be null");
        if (attachments.isEmpty()) {
            return pdf.clone();
        }
        // Imported pages refer to objects of their source document, so all sources stay open until saved
        List<PDDocument> sources = new ArrayList<>();
        try (PDDocument target = Loader.loadPDF(pdf)) {
            for (Attachment attachment : attachments) {
                PDDocument source = load(attachment);
                sources.add(source);
                for (PDPage page : source.getPages()) {
                    target.importPage(page);
                }
            }
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            target.save(result);
            return result.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("cannot append the attachments", e);
        } finally {
            for (PDDocument source : sources) {
                try {
                    source.close();
                } catch (IOException e) {
                    // nothing was written to it
                }
            }
        }
    }

    private static PDDocument load(Attachment attachment) throws InvoiceValidationException {
        try {
            return Loader.loadPDF(attachment.content());
        } catch (InvalidPasswordException e) {
            throw new InvoiceValidationException("the attachment " + attachment.fileName() + " is password-protected;"
                    + " export it without a password", e);
        } catch (IOException e) {
            throw new InvoiceValidationException("the attachment " + attachment.fileName() + " is not a readable PDF: "
                    + e.getMessage(), e);
        }
    }

    /**
     * Checks that the PDF complies with PDF/A-3b, e.g. the invoice with the appended pages of the attachments. Typical
     * problems of attachments: fonts that are not embedded, CMYK colors.
     *
     * @return the violated rules (at most {@value #MAX_PDF_A_PROBLEMS}); empty if it complies
     * @throws InvoiceValidationException if the PDF cannot be checked at all, e.g. because it is encrypted
     */
    List<String> checkPdfA(byte[] pdf) throws InvoiceValidationException {
        Objects.requireNonNull(pdf, "pdf must not be null");
        try (PDFAParser parser = Foundries.defaultInstance().createParser(new ByteArrayInputStream(pdf), FLAVOUR);
             PDFAValidator validator = Foundries.defaultInstance().createValidator(FLAVOUR, false)) {
            ValidationResult result = validator.validate(parser);
            if (result.isCompliant()) {
                return List.of();
            }
            return result.getTestAssertions().stream()
                    .filter(assertion -> assertion.getStatus() == TestAssertion.Status.FAILED)
                    .map(assertion -> "not PDF/A-3b: rule " + assertion.getRuleId().getClause() + "-"
                            + assertion.getRuleId().getTestNumber() + ": " + assertion.getMessage())
                    .distinct()
                    .limit(MAX_PDF_A_PROBLEMS)
                    .toList();
        } catch (EncryptedPdfException e) {
            throw new InvoiceValidationException("the PDF is encrypted and cannot be checked for PDF/A", e);
        } catch (ModelParsingException e) {
            throw new InvoiceValidationException("the PDF cannot be checked for PDF/A: " + e.getMessage(), e);
        } catch (ValidationException e) {
            throw new InvoiceValidationException("the PDF/A check failed: " + e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (Exception e) {
            // close() of parser and validator declares Exception
            throw new IllegalStateException("the PDF/A check failed: " + e.getMessage(), e);
        }
    }
}
