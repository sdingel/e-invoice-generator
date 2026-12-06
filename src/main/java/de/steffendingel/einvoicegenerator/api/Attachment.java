package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import java.util.Arrays;
import java.util.Objects;

/**
 * A document attached to an invoice (BG-24), e.g. a timesheet. Always a PDF for now, so there is no MIME type;
 * the model does not check the content, an unusable PDF is reported when the invoice is written.
 *
 * @param fileName    file name (BT-125-2), e.g. "timesheet-2026-10.pdf"; unique within an invoice
 * @param description description (BT-123), e.g. "Tätigkeitsnachweis 10/2026"
 * @param content     content of the file (BT-125), not empty
 */
public record Attachment(String fileName, String description, byte[] content) {

    public Attachment {
        requireText(fileName, "fileName");
        requireText(description, "description");
        Objects.requireNonNull(content, "content must not be null");
        if (content.length == 0) {
            throw new IllegalArgumentException("content must not be empty");
        }
        content = content.clone();
    }

    /**
     * The content of the file.
     *
     * @return a copy, so the attachment cannot be changed from outside
     */
    @Override
    public byte[] content() {
        return content.clone();
    }

    // Records compare arrays by reference; compare the content instead.

    @Override
    public boolean equals(Object other) {
        return other instanceof Attachment that
                && fileName.equals(that.fileName)
                && description.equals(that.description)
                && Arrays.equals(content, that.content);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fileName, description, Arrays.hashCode(content));
    }

    @Override
    public String toString() {
        return "Attachment[fileName=" + fileName + ", description=" + description + ", content=" + content.length
                + " bytes]";
    }
}
