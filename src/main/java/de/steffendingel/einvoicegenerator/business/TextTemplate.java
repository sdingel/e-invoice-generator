package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A text from the configuration with placeholders such as {@code {dueDate}}, e.g. the payment note and the
 * timesheet label. Placeholders take no format; the values are formatted by the caller (with
 * {@link DisplayFormat}).
 *
 * <p>Checked when it is created: unknown placeholders and unmatched braces are errors.
 */
public final class TextTemplate {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)}");

    private final String template;
    private final Set<String> placeholders;

    /**
     * @param what         what the text is, for error messages, e.g. "payment note"
     * @param template     the text, or {@code null} for the default
     * @param defaultValue the default
     * @param placeholders the names of the allowed placeholders, e.g. {@code dueDate}
     * @throws IllegalArgumentException for a blank text, unknown placeholders or unmatched braces
     */
    public TextTemplate(String what, String template, String defaultValue, Set<String> placeholders) {
        Objects.requireNonNull(what, "what must not be null");
        this.placeholders = Set.copyOf(placeholders);
        String text = template != null ? template
                : Objects.requireNonNull(defaultValue, "defaultValue must not be null");
        if (text.isBlank()) {
            throw new IllegalArgumentException(what + " must not be blank (leave the key out for the default \""
                    + defaultValue + "\")");
        }
        this.template = text.trim();
        Matcher matcher = PLACEHOLDER.matcher(this.template);
        StringBuilder rest = new StringBuilder();
        while (matcher.find()) {
            if (!this.placeholders.contains(matcher.group(1))) {
                throw new IllegalArgumentException("unknown placeholder in " + what + ": " + matcher.group()
                        + " (known: " + known() + "; placeholders take no format, it comes from displayFormat)");
            }
            matcher.appendReplacement(rest, "");
        }
        matcher.appendTail(rest);
        if (rest.indexOf("{") >= 0 || rest.indexOf("}") >= 0) {
            throw new IllegalArgumentException("unmatched brace in " + what + ": " + this.template);
        }
    }

    /**
     * Replaces the placeholders.
     *
     * @param values the formatted value of every placeholder
     */
    public String format(Map<String, String> values) {
        Objects.requireNonNull(values, "values must not be null");
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value == null) {
                throw new IllegalArgumentException("no value for placeholder " + matcher.group());
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    private String known() {
        return placeholders.stream().sorted().map(name -> "{" + name + "}").collect(Collectors.joining(", "));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof TextTemplate that && template.equals(that.template)
                && placeholders.equals(that.placeholders);
    }

    @Override
    public int hashCode() {
        return template.hashCode();
    }

    @Override
    public String toString() {
        return template;
    }
}
