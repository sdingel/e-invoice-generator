package de.steffendingel.einvoicegenerator.xml;

import de.steffendingel.einvoicegenerator.api.Invoice;
import de.steffendingel.einvoicegenerator.api.InvoiceCodec;
import de.steffendingel.einvoicegenerator.api.InvoiceFormat;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.InvoiceWithFormat;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Locale;
import java.util.Objects;

/**
 * The XML layer: writes and reads {@link InvoiceFormat#CII}, UN/CEFACT Cross Industry Invoice XML according to
 * EN 16931, with own code (a FreeMarker template for writing, XPath for reading). It needs no configuration: the
 * XML is determined by the invoice alone.
 *
 * <p>Every written XML is read back and compared with the invoice, so that nothing leaves the layer that it does
 * not read back to the same invoice (e.g. a control character, which XML does not allow, or a carriage return,
 * which the XML parser turns into a line feed). This is the validation of {@link #writeInvoice}; the validation
 * against EN 16931 is done by the ZUGFeRD layer and by the tests.
 */
public final class XmlInvoiceCodec implements InvoiceCodec {

    private final CiiWriter writer = new CiiWriter();
    private final CiiReader reader = new CiiReader();

    /**
     * @throws java.io.UncheckedIOException if the built-in template cannot be loaded
     */
    public XmlInvoiceCodec() {
        // the template is loaded by CiiWriter
    }

    /**
     * Writes the invoice as CII XML.
     *
     * @param invoiceWithFormat the invoice, with format {@link InvoiceFormat#CII}
     * @return the CII XML in UTF-8
     * @throws InvoiceValidationException if the written XML does not read back to the same invoice
     * @throws IllegalArgumentException   if the format is not {@link InvoiceFormat#CII}
     */
    @Override
    public byte[] writeInvoice(InvoiceWithFormat invoiceWithFormat) throws InvoiceValidationException {
        Objects.requireNonNull(invoiceWithFormat, "invoiceWithFormat must not be null");
        if (invoiceWithFormat.format() != InvoiceFormat.CII) {
            throw new IllegalArgumentException("the XML layer writes only " + InvoiceFormat.CII + ", not "
                    + invoiceWithFormat.format());
        }
        Invoice invoice = invoiceWithFormat.invoice();
        byte[] xml = writer.write(invoice);
        Invoice read;
        try {
            read = reader.read(xml);
        } catch (InvoiceValidationException e) {
            throw new InvoiceValidationException("the written XML cannot be read back: " + e.getMessage(), e);
        }
        if (!read.equals(invoice)) {
            throw new InvoiceValidationException("the written XML does not read back to the same invoice: "
                    + difference(invoice, read));
        }
        return xml;
    }

    /**
     * Reads CII XML.
     *
     * @param input the CII XML
     * @return the invoice with format {@link InvoiceFormat#CII}
     * @throws InvoiceValidationException if the input is not CII XML according to EN 16931 that this tool can have
     *                                    written; the message names the first violation
     */
    @Override
    public InvoiceWithFormat readInvoice(byte[] input) throws InvoiceValidationException {
        Objects.requireNonNull(input, "input must not be null");
        return new InvoiceWithFormat(reader.read(input), InvoiceFormat.CII);
    }

    /** The first component of the invoice that differs, e.g. "paymentTerms is "a\nb" instead of "a\r\nb"". */
    private static String difference(Invoice written, Invoice read) {
        for (RecordComponent component : Invoice.class.getRecordComponents()) {
            Object expected = value(component, written);
            Object actual = value(component, read);
            if (!Objects.equals(expected, actual)) {
                return component.getName() + " is " + quoted(actual) + " instead of " + quoted(expected);
            }
        }
        return read + " instead of " + written;
    }

    private static Object value(RecordComponent component, Invoice invoice) {
        try {
            return component.getAccessor().invoke(invoice);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("cannot read " + component.getName(), e);
        }
    }

    /** Strings in quotes with control characters escaped, so that the difference is visible. */
    private static String quoted(Object value) {
        if (!(value instanceof String text)) {
            return String.valueOf(value);
        }
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> quoted.append(Character.isISOControl(c)
                        ? String.format(Locale.ROOT, "\\u%04x", (int) c) : String.valueOf(c));
            }
        }
        return quoted.append('"').toString();
    }
}
