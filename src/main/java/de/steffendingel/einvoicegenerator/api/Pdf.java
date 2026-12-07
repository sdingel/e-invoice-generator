package de.steffendingel.einvoicegenerator.api;

import java.nio.charset.StandardCharsets;

/** Recognizes a PDF by its content, e.g. a timesheet in the dialog or a stored invoice when reading. */
public final class Pdf {

    private static final String SIGNATURE = "%PDF-";

    private Pdf() {
    }

    /**
     * Whether the content is a PDF: it starts with "%PDF-". Whether it can be used (e.g. not password-protected)
     * is not checked.
     *
     * @param content the content of a file
     * @return whether it starts with the PDF signature
     */
    public static boolean isPdf(byte[] content) {
        return content.length >= SIGNATURE.length()
                && new String(content, 0, SIGNATURE.length(), StandardCharsets.US_ASCII).equals(SIGNATURE);
    }
}
