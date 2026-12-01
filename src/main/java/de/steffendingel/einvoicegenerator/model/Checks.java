package de.steffendingel.einvoicegenerator.model;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/** Argument checks shared by the records in this package. */
final class Checks {

    /** Country code, two check digits and 11 to 30 letters or digits: 15 to 34 characters in total. */
    private static final Pattern IBAN = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}");

    private Checks() {
    }

    static void requireText(String value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    /** Returns {@code null} for a missing or blank optional value, otherwise the value itself. */
    static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /** The references used on an invoice: {@link References#NONE} for {@code null}, never {@link References#ASK}. */
    static References requireAnswered(References references) {
        if (references == null) {
            return References.NONE;
        }
        if (references.containsAsk()) {
            throw new IllegalArgumentException("references must not contain " + References.ASK + ": " + references);
        }
        return references;
    }

    static void requirePositive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }

    static void requireNotNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() < 0) {
            throw new IllegalArgumentException(name + " must not be negative: " + value);
        }
    }

    static void requireNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() >= 0) {
            throw new IllegalArgumentException(name + " must be negative: " + value);
        }
    }

    static void requireNotPositive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() > 0) {
            throw new IllegalArgumentException(name + " must not be positive: " + value);
        }
    }

    /**
     * Positive with at most two decimals (e.g. quarter hours, whole cents), so that the value in the XML
     * is exactly the one shown in the PDF.
     */
    static void requirePositiveWithTwoDecimals(BigDecimal value, String name) {
        requirePositive(value, name);
        if (value.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(name + " must have at most two decimals: " + value.toPlainString());
        }
    }

    /** Format and check digits (ISO 7064 mod 97-10) of an IBAN without spaces. */
    static void requireIban(String iban, String name) {
        requireText(iban, name);
        if (!IBAN.matcher(iban).matches()) {
            throw new IllegalArgumentException(name + " must consist of a country code, two check digits and"
                    + " 11 to 30 upper-case letters or digits: " + iban);
        }
        String rearranged = iban.substring(4) + iban.substring(0, 4);
        int remainder = 0;
        for (char c : rearranged.toCharArray()) {
            int digits = Character.digit(c, 36); // 0–9 stay, A = 10 … Z = 35
            remainder = (remainder * (digits < 10 ? 10 : 100) + digits) % 97;
        }
        if (remainder != 1) {
            throw new IllegalArgumentException(name + " has wrong check digits: " + iban);
        }
    }
}
