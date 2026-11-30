package de.steffendingel.einvoicegenerator.model;

import static de.steffendingel.einvoicegenerator.model.Checks.requireText;

import java.time.LocalDate;
import java.util.Objects;

/**
 * The invoice that an invoice refers to, e.g. the original invoice of a cancellation.
 *
 * @param number number of the preceding invoice (BT-25)
 * @param date   issue date of the preceding invoice (BT-26)
 */
public record PrecedingInvoice(String number, LocalDate date) {

    public PrecedingInvoice {
        requireText(number, "number");
        Objects.requireNonNull(date, "date must not be null");
    }
}
