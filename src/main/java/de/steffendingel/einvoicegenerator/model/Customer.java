package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requirePositiveWithTwoDecimals;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import de.steffendingel.einvoicegenerator.api.Address;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A customer as configured in {@code customers.yaml}.
 *
 * @param id              short identifier, e.g. for selecting the customer in the dialog: lowercase letters,
 *                        digits and hyphens with at least one letter (e.g. "muster-ag"), so that it is
 *                        unique regardless of case and cannot be confused with a number in the dialog
 * @param shortName       short name, e.g. for file names; optional, defaults to {@code name}
 * @param vatId           VAT identification number of the customer, optional
 * @param email           invoice e-mail address, optional
 * @param hourlyRate      net price per hour, at most two decimals (whole cents)
 * @param paymentTermDays days between invoice date and due date, at least 1
 * @param itemText        text of the single invoice line
 * @param references      configured references (defaults for the dialog, may be {@link References#ASK}),
 *                        never {@code null}
 * @param fields          free placeholders for the template (e.g. a contact person), never {@code null}
 */
public record Customer(String id, String name, String shortName, Address address, String vatId, String email,
                       BigDecimal hourlyRate, int paymentTermDays, String itemText,
                       References references, Map<String, String> fields) {

    private static final Pattern ID = Pattern.compile("[\\p{Ll}0-9-]*\\p{Ll}[\\p{Ll}0-9-]*");

    public Customer {
        requireText(id, "id");
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("id must consist of lowercase letters, digits and hyphens and contain"
                    + " at least one letter, e.g. \"muster-ag\": " + id);
        }
        requireText(name, "name");
        shortName = optionalText(shortName) == null ? name : shortName;
        Objects.requireNonNull(address, "address must not be null");
        vatId = optionalText(vatId);
        email = optionalText(email);
        requirePositiveWithTwoDecimals(hourlyRate, "hourlyRate");
        if (paymentTermDays < 1) {
            throw new IllegalArgumentException("paymentTermDays must be at least 1: " + paymentTermDays);
        }
        requireText(itemText, "itemText");
        references = references == null ? References.NONE : references;
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }
}
