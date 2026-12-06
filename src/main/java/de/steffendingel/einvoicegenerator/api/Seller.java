package de.steffendingel.einvoicegenerator.api;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireBic;
import static de.steffendingel.einvoicegenerator.api.Checks.requireIban;
import static de.steffendingel.einvoicegenerator.api.Checks.requireText;

import java.util.Objects;

/**
 * The invoicing party. Contains only data that is also needed in the e-invoice XML; display-only
 * details (mobile number, website, ...) are part of the template.
 *
 * <p>For a freelancer, the contact of the invoice (BG-6) is the seller: name, email and phone are
 * written as the seller's contact.
 *
 * @param vatId     VAT identification number, optional if a tax number is given
 * @param taxNumber tax number, optional if a VAT identification number is given
 * @param iban      IBAN; spaces are removed, format and check digits are checked
 * @param phone     optional phone number (free text, no format check), contact phone (BT-42)
 */
public record Seller(String name, Address address, String vatId, String taxNumber,
                     String iban, String bic, String email, String phone) {

    public Seller {
        requireText(name, "name");
        Objects.requireNonNull(address, "address must not be null");
        vatId = optionalText(vatId);
        taxNumber = optionalText(taxNumber);
        if (vatId == null && taxNumber == null) {
            throw new IllegalArgumentException("either vatId or taxNumber is required");
        }
        requireText(iban, "iban");
        iban = iban.replace(" ", "");
        requireIban(iban, "iban");
        bic = optionalText(bic);
        if (bic != null) {
            bic = bic.replace(" ", "");
            requireBic(bic, "bic");
        }
        requireText(email, "email");
        phone = optionalText(phone);
    }
}
