package de.steffendingel.einvoicegenerator.zugferd;

import static de.steffendingel.einvoicegenerator.api.Checks.optionalText;
import static de.steffendingel.einvoicegenerator.api.Checks.requireBic;
import static de.steffendingel.einvoicegenerator.api.Checks.requireIban;

import de.steffendingel.einvoicegenerator.api.Seller;

import java.util.Objects;

/**
 * The bank details of the configured seller, for display in the template ({@code bankAccount}): they belong to the
 * letterhead, so the footer of a cancellation shows them as well, although a cancellation has no bank details in
 * the XML (BG-16) and its seller has none in the model ({@link Seller#withoutBankDetails()}). For an invoice, they
 * must be the bank details of its seller, so that PDF and XML do not contradict each other; {@link HtmlCreator}
 * checks this.
 *
 * @param iban IBAN; spaces are removed, format and check digits are checked (as in {@link Seller})
 * @param bic  BIC, optional; spaces are removed, the format is checked (as in {@link Seller})
 */
public record BankAccount(String iban, String bic) {

    public BankAccount {
        Objects.requireNonNull(iban, "iban must not be null");
        iban = iban.replace(" ", "");
        requireIban(iban, "iban");
        bic = optionalText(bic);
        if (bic != null) {
            bic = bic.replace(" ", "");
            requireBic(bic, "bic");
        }
    }

    /**
     * The bank details of a seller, e.g. of the configured one.
     *
     * @param seller the seller, with an IBAN
     * @return IBAN and BIC of the seller
     * @throws IllegalArgumentException if the seller has no IBAN
     */
    public static BankAccount of(Seller seller) {
        Objects.requireNonNull(seller, "seller must not be null");
        if (seller.iban() == null) {
            throw new IllegalArgumentException("seller.iban is missing");
        }
        return new BankAccount(seller.iban(), seller.bic());
    }

    /**
     * Whether these are the bank details of the seller.
     *
     * @param seller the seller, e.g. of an invoice
     * @return {@code true} if IBAN and BIC are equal (both without a BIC counts as equal)
     */
    boolean isOf(Seller seller) {
        return iban.equals(seller.iban()) && Objects.equals(bic, seller.bic());
    }
}
