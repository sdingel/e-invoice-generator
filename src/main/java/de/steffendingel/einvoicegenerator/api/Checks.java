package de.steffendingel.einvoicegenerator.api;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Argument checks shared by the records of the model and the configuration types of the other packages, so
 * that the same value is checked the same way everywhere. Checks that normalize a value return it.
 */
public final class Checks {

    /** Country code, two check digits and 11 to 30 letters or digits: 15 to 34 characters in total. */
    private static final Pattern IBAN = Pattern.compile("[A-Z]{2}[0-9]{2}[A-Z0-9]{11,30}");
    private static final Pattern BIC = Pattern.compile("[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    /** Quantities, prices and amounts have two decimals (whole cents, quarter hours). */
    private static final int DECIMALS = 2;

    private static final BigDecimal HUNDRED = new BigDecimal("100");

    private Checks() {
    }

    /**
     * Not {@code null} and not blank.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requireText(String value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }

    /**
     * An optional text.
     *
     * @param value the value
     * @return {@code null} for a missing or blank value, otherwise the value itself
     */
    public static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    /**
     * Greater than 0.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requirePositive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() <= 0) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }

    /**
     * 0 or greater.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requireNotNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() < 0) {
            throw new IllegalArgumentException(name + " must not be negative: " + value);
        }
    }

    /**
     * Less than 0.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requireNegative(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() >= 0) {
            throw new IllegalArgumentException(name + " must be negative: " + value);
        }
    }

    /**
     * 0 or less.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requireNotPositive(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.signum() > 0) {
            throw new IllegalArgumentException(name + " must not be positive: " + value);
        }
    }

    /**
     * Positive with at most two decimals (e.g. quarter hours, whole cents), so that the value in the XML
     * is exactly the one shown in the PDF.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     */
    public static void requirePositiveWithTwoDecimals(BigDecimal value, String name) {
        requirePositive(value, name);
        requireTwoDecimals(value, name);
    }

    /**
     * At most two decimals; returns the value with exactly two decimals (37.5 becomes 37.50), so that
     * {@code equals} of the records does not depend on the scale.
     *
     * @param value the value
     * @param name  the name of the value in the error message
     * @return the value with two decimals
     * @throws IllegalArgumentException if the value would lose decimals
     */
    public static BigDecimal requireTwoDecimals(BigDecimal value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.stripTrailingZeros().scale() > DECIMALS) {
            throw new IllegalArgumentException(name + " must have at most two decimals: " + value.toPlainString());
        }
        return value.setScale(DECIMALS);
    }

    /**
     * A VAT rate in percent: greater than 0 and less than 100, with at most two decimals. Only the standard
     * rate (category S) is supported: 0 % would need another category and an exemption reason. At most two
     * decimals, so that the rate in the XML is exactly the one shown in the PDF.
     *
     * @param vatRate the rate
     * @param name    the name of the value in the error message
     * @return the rate without trailing zeros (19.00 becomes 19, 2E+1 becomes 20)
     */
    public static BigDecimal requireVatRate(BigDecimal vatRate, String name) {
        Objects.requireNonNull(vatRate, name + " must not be null");
        if (vatRate.signum() <= 0 || vatRate.compareTo(HUNDRED) >= 0) {
            throw new IllegalArgumentException(name + " must be greater than 0 and less than 100 (in percent, e.g. 19): "
                    + vatRate.toPlainString());
        }
        BigDecimal normalized = vatRate.stripTrailingZeros();
        if (normalized.scale() > DECIMALS) {
            throw new IllegalArgumentException(name + " must have at most two decimals: " + vatRate.toPlainString());
        }
        return normalized.scale() < 0 ? normalized.setScale(0) : normalized;
    }

    /**
     * An ISO 4217 currency code with two decimals. Only currencies with two decimals: no minor units (e.g. JPY)
     * would hide cents that are in the XML, three decimals (e.g. KWD) cannot be represented in EN 16931, and
     * codes that are not real currencies (e.g. XAU, XXX) have no decimals defined (-1). Historical codes (e.g.
     * DEM) cannot be told apart and are left to the e-invoice validation (BR-CL-04).
     *
     * @param currency the code
     * @param name     the name of the value in the error message
     */
    public static void requireCurrency(String currency, String name) {
        requireText(currency, name);
        // checked first: Currency.getInstance("dkk") would report an invalid country code
        if (!CURRENCY.matcher(currency).matches()) {
            throw new IllegalArgumentException(name + " must be an ISO 4217 code of three uppercase letters like"
                    + " \"EUR\": " + currency);
        }
        Currency known;
        try {
            known = Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(name + " is not a known ISO 4217 code: " + currency, e);
        }
        if (known.getDefaultFractionDigits() != DECIMALS) {
            throw new IllegalArgumentException(name + " must have exactly two decimals (minor units), "
                    + describeDecimals(known.getDefaultFractionDigits()) + ": " + currency);
        }
    }

    private static String describeDecimals(int decimals) {
        return switch (decimals) {
            case -1 -> "but none are defined for it (not a real currency)";
            case 0 -> "but it has none";
            default -> "but it has " + decimals;
        };
    }

    /**
     * Format and check digits (ISO 7064 mod 97-10) of an IBAN without spaces.
     *
     * @param iban the IBAN
     * @param name the name of the value in the error message
     */
    public static void requireIban(String iban, String name) {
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

    /**
     * Format of a BIC (ISO 9362) without spaces: 4 letters for the bank, 2 for the country, 2 letters or digits for
     * the location and optionally 3 for the branch. A BIC has no check digits.
     *
     * @param bic  the BIC
     * @param name the name of the value in the error message
     */
    public static void requireBic(String bic, String name) {
        requireText(bic, name);
        if (!BIC.matcher(bic).matches()) {
            throw new IllegalArgumentException(name + " must consist of 8 or 11 upper-case letters or digits (bank,"
                    + " country, location, optional branch): " + bic);
        }
    }
}
