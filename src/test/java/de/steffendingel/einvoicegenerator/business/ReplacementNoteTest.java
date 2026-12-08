package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.PrecedingInvoice;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReplacementNoteTest {

    private static final CancelledInvoice REPLACED = new CancelledInvoice(
            new PrecedingInvoice("301", LocalDate.of(2026, 11, 3)),
            new PrecedingInvoice("303", LocalDate.of(2026, 11, 10)));

    @Test
    void defaultRefersToTheCancelledInvoiceAndItsCancellation() {
        assertThat(new ReplacementNote(null).format(REPLACED, DisplayFormat.defaults()))
                .isEqualTo("Diese Rechnung ersetzt Rechnung 301 vom 03.11.2026, die mit Stornorechnung 303 vom"
                        + " 10.11.2026 storniert wurde.");
    }

    @Test
    void replacesAllPlaceholdersInTheDateFormat() {
        DisplayFormat format = new DisplayFormat("yyyy-MM-dd", null, null, null, null, null, null, null);
        ReplacementNote note = new ReplacementNote("Replaces invoice {precedingInvoiceNumber} of"
                + " {precedingInvoiceDate}, cancelled by {cancellationNumber} of {cancellationDate}.");

        assertThat(note.format(REPLACED, format))
                .isEqualTo("Replaces invoice 301 of 2026-11-03, cancelled by 303 of 2026-11-10.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bis {dueDate}", "Am {invoiceDate}", "Rechnung {number}"})
    void rejectsUnknownPlaceholders(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new ReplacementNote(template))
                .withMessageContaining("unknown placeholder in replacement note")
                .withMessageContaining("known: {cancellationDate}, {cancellationNumber}, {precedingInvoiceDate},"
                        + " {precedingInvoiceNumber}");
    }

    @Test
    void rejectsABlankNote() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ReplacementNote(" "))
                .withMessageContaining("replacement note must not be blank");
    }
}
