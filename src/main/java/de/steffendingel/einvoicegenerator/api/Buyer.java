package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireEmail;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import java.util.Objects;

/**
 * The buyer of an invoice.
 *
 * @param name           name (BT-44)
 * @param address        postal address (BG-8)
 * @param customerNumber the seller's number of the buyer (BT-46), free text
 * @param email          invoice e-mail address (BT-49), optional; its plausibility is checked
 *                       ({@link Checks#requireEmail})
 * @param contact        contact person (BT-56), optional
 */
public record Buyer(String name, Address address, String customerNumber, String email, String contact) {

    public Buyer {
        requireText(name, "name");
        Objects.requireNonNull(address, "address must not be null");
        requireText(customerNumber, "customerNumber");
        email = optionalText(email);
        if (email != null) {
            requireEmail(email, "email");
        }
        contact = optionalText(contact);
    }
}
