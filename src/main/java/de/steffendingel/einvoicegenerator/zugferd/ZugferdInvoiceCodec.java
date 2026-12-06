package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * The ZUGFeRD layer: writes and reads {@link InvoiceFormat#ZUGFERD}, a PDF/A-3b invoice with embedded CII XML
 * (profile EN 16931). All XML work is done by the delegate, any implementation of {@link InvoiceCodec} that writes
 * and reads {@link InvoiceFormat#CII}; calls for CII are passed through to it unchanged.
 *
 * <p><b>Writing</b> a ZUGFeRD invoice has four steps, in this order:
 * <ol>
 *   <li>create the HTML from the invoice: fill the template ({@link HtmlCreator});</li>
 *   <li>create the PDF: render it as PDF/A-3b, read the text back, append the pages of the attachments and check
 *       PDF/A-3b with veraPDF ({@link PdfCreator});</li>
 *   <li>create the XML with the delegate and embed it ({@link XmlEmbedder}); the pages are appended before, because
 *       appending pages afterwards breaks the XMP metadata and the PDF/A conformance;</li>
 *   <li>validate the finished invoice with Mustang ({@link ZugferdValidator}).</li>
 * </ol>
 * Every invoice it writes is validated; the findings are an {@link InvoiceValidationException}.
 *
 * <p><b>Reading</b> a PDF extracts the embedded {@code factur-x.xml} ({@link XmlExtractor}) and reads it with the
 * delegate: the data come only from the XML, never from the visible PDF. Anything that is not a PDF goes to the
 * delegate directly. There is no validation when reading.
 *
 * <p><b>Configuration</b> ({@link ZugferdConfiguration}): template, logo, number and date formats and the producer, all
 * layout. Template, logo, the images in the directory of the template and the fonts are read in the constructor, so
 * that writing and reading do no file I/O and a missing file is noticed at start-up.
 */
public final class ZugferdInvoiceCodec implements InvoiceCodec {

    private final InvoiceCodec delegate;
    private final HtmlCreator htmlCreator;
    private final PdfCreator pdfCreator;
    private final XmlEmbedder xmlEmbedder;
    private final ZugferdValidator validator = new ZugferdValidator();
    private final XmlExtractor extractor = new XmlExtractor();

    /**
     * @param delegate      writes and reads the CII XML, e.g. the XML layer
     * @param configuration template, logo, formats and producer
     * @throws IOException if the template, the logo, an image or a font cannot be read, or the template has a syntax
     *                     error
     */
    public ZugferdInvoiceCodec(InvoiceCodec delegate, ZugferdConfiguration configuration) throws IOException {
        this.delegate = Objects.requireNonNull(delegate, "delegate must not be null");
        Objects.requireNonNull(configuration, "configuration must not be null");
        Images images = Images.load(configuration.template(), configuration.logo());
        this.htmlCreator = new HtmlCreator(configuration.template(), images.logoUri(), configuration.displayFormat());
        this.pdfCreator = new PdfCreator(images, configuration.displayFormat());
        this.xmlEmbedder = new XmlEmbedder(delegate, configuration.producer(), configuration.creator());
    }

    /**
     * Writes a ZUGFeRD invoice, or passes any other format to the delegate.
     *
     * @param invoiceWithFormat the invoice and the format to write
     * @return the ZUGFeRD invoice (PDF), or what the delegate writes
     * @throws InvoiceValidationException if the invoice fails a check (all findings, one per line), the template
     *                                    contains an error or an attachment is not a usable PDF
     */
    @Override
    public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
        Objects.requireNonNull(invoiceWithFormat, "invoiceWithFormat must not be null");
        if (invoiceWithFormat.format() != InvoiceFormat.ZUGFERD) {
            return delegate.writeInvoice(invoiceWithFormat);
        }
        Invoice invoice = invoiceWithFormat.invoice();
        String xhtml = htmlCreator.create(invoice);
        byte[] pdf = pdfCreator.create(invoice, xhtml);
        byte[] zugferd = xmlEmbedder.embed(invoice, pdf);
        validator.validate(zugferd);
        return zugferd;
    }

    /**
     * Reads a ZUGFeRD invoice from the XML embedded in the PDF; anything that is not a PDF is read by the delegate.
     *
     * @param input the complete document
     * @return the invoice, with {@link InvoiceFormat#ZUGFERD} for a PDF
     * @throws InvoiceValidationException if the PDF has no embedded {@code factur-x.xml}, or the XML is not an
     *                                    invoice this tool can have written
     */
    @Override
    public InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException {
        Objects.requireNonNull(input, "input must not be null");
        if (!isPdf(input)) {
            return delegate.readInvoice(input);
        }
        byte[] xml = extractor.extract(input);
        InvoiceWithFormat read;
        try {
            read = delegate.readInvoice(xml);
        } catch (InvoiceValidationException e) {
            throw new InvoiceValidationException(XmlExtractor.FILE_NAME + ": " + e.getMessage(), e);
        }
        if (read.format() != InvoiceFormat.CII) {
            throw new InvoiceValidationException("the embedded " + XmlExtractor.FILE_NAME + " is not " + InvoiceFormat.CII
                    + " but " + read.format());
        }
        return new InvoiceWithFormat(read.invoice(), InvoiceFormat.ZUGFERD);
    }

    /** A PDF starts with "%PDF-". */
    static boolean isPdf(byte[] input) {
        return input.length >= 5 && new String(input, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-");
    }
}
