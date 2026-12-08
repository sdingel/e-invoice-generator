package de.steffendingel.einvoicegenerator.business;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A text of {@code settings.yaml} with placeholders, built on a {@link TextTemplate}: the payment note, the payment
 * reference, the cancellation note, the replacement note and the timesheet label. Two texts are equal if they are of
 * the same kind and have the same template.
 */
abstract sealed class TemplatedText permits PaymentNote, PaymentReference, CancellationNote, ReplacementNote,
        TimesheetLabel {

    private final TextTemplate template;

    /**
     * @param what         what the text is, for error messages, e.g. "payment note"
     * @param template     the text, or {@code null} for the default
     * @param defaultValue the default
     * @param placeholders the names of the allowed placeholders
     * @throws IllegalArgumentException for a blank text, unknown placeholders or unmatched braces
     */
    TemplatedText(String what, String template, String defaultValue, Set<String> placeholders) {
        this.template = new TextTemplate(what, template, defaultValue, placeholders);
    }

    /** Replaces the placeholders with the formatted values. */
    final String replacePlaceholders(Map<String, String> values) {
        return template.format(values);
    }

    @Override
    public final boolean equals(Object other) {
        return other != null && other.getClass() == getClass() && template.equals(((TemplatedText) other).template);
    }

    @Override
    public final int hashCode() {
        return Objects.hash(getClass(), template);
    }

    @Override
    public final String toString() {
        return template.toString();
    }
}
