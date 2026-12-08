package de.steffendingel.einvoicegenerator.business;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireEmail;
import static de.steffendingel.einvoicegenerator.api.Checks.requirePositiveWithTwoDecimals;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import de.steffendingel.einvoicegenerator.api.Address;
import de.steffendingel.einvoicegenerator.api.Invoice;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A customer as configured in {@code customers.yaml}.
 *
 * @param id              short identifier, e.g. for selecting the customer in the dialog: lowercase letters,
 *                        digits and hyphens with at least one letter (e.g. "muster-ag"), so that it is
 *                        unique regardless of case and cannot be confused with a number in the dialog
 * @param name            name of the customer, the buyer on the invoice (BT-44)
 * @param shortName       short name, e.g. for file names; optional, defaults to {@code name}
 * @param address         postal address of the buyer (BG-8)
 * @param customerNumber  the customer number in the XML (buyer identifier, BT-46): free text, unique among
 *                        the customers and never changed once it was used on an invoice
 * @param contact         contact person at the customer (BT-56), e.g. "Erika Musterfrau", optional
 * @param email           invoice e-mail address, the electronic address of the buyer (BT-49), optional; its
 *                        plausibility is checked like that of the buyer
 * @param hourlyRate      net price per hour, at most two decimals (whole cents)
 * @param paymentTermDays days between invoice date and due date, at least 1
 * @param itemName        name of the single invoice line (BT-153)
 * @param references      configured references (defaults for the dialog, may be {@link ConfiguredReferences#ASK}),
 *                        never {@code null}
 */
public record Customer(String id, String name, String shortName, Address address, String customerNumber,
                       String contact, String email, BigDecimal hourlyRate, int paymentTermDays, String itemName,
                       ConfiguredReferences references, TimesheetSelection timesheet) {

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
        requireText(customerNumber, "customerNumber");
        contact = optionalText(contact);
        email = optionalText(email);
        if (email != null) {
            // checked by the Buyer of the invoice too; here, so that a typo is reported when loading customers.yaml
            requireEmail(email, "email");
        }
        requirePositiveWithTwoDecimals(hourlyRate, "hourlyRate");
        if (paymentTermDays < 1) {
            throw new IllegalArgumentException("paymentTermDays must be at least 1: " + paymentTermDays);
        }
        requireText(itemName, "itemName");
        references = references == null ? ConfiguredReferences.NONE : references;
        timesheet = timesheet == null ? TimesheetSelection.NONE : timesheet;
    }

    /** The same customer with another timesheet selection, e.g. with the resolved directory. */
    public Customer withTimesheet(TimesheetSelection timesheet) {
        return new Customer(id, name, shortName, address, customerNumber, contact, email, hourlyRate, paymentTermDays,
                itemName, references, timesheet);
    }

    /**
     * Whether the buyer of the invoice is this customer: the customer number identifies the customer, also after a
     * change of the name or address.
     */
    public boolean isBuyerOf(Invoice invoice) {
        return customerNumber.equals(invoice.buyer().customerNumber());
    }
}
