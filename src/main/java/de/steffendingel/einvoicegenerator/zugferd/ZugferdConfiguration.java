package de.steffendingel.einvoicegenerator.zugferd;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.nio.file.Path;
import java.util.Objects;

/**
 * The configuration of the ZUGFeRD layer: layout only, the XML is determined by the invoice alone.
 *
 * @param template      own invoice template ({@code .ftlh}), or {@code null} for the built-in one; the images in its
 *                      directory can be used by it (see {@link ZugferdInvoiceCodec})
 * @param logo          logo (PDF, PNG or JPEG) for the template, or {@code null} for none
 * @param displayFormat number and date formats of the template, also for the texts that the text check expects
 * @param producer      the producer of the PDF, e.g. "E-Invoice Generator 0.1.0"
 * @param creator       the creating application, e.g. "E-Invoice Generator 0.1.0 (https://...)", as creator of the
 *                      document information and creator tool of the XMP metadata
 */
public record ZugferdConfiguration(Path template, Path logo, DisplayFormat displayFormat, String producer,
                                   String creator) {

    public ZugferdConfiguration {
        Objects.requireNonNull(displayFormat, "displayFormat must not be null");
        requireText(producer, "producer");
        requireText(creator, "creator");
    }

    /**
     * The built-in template, no logo, the default formats and the given producer as creator, e.g. for tests.
     *
     * @param producer the producer and creator of the PDF
     * @return the configuration
     */
    public static ZugferdConfiguration defaults(String producer) {
        return new ZugferdConfiguration(null, null, DisplayFormat.defaults(), producer, producer);
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
