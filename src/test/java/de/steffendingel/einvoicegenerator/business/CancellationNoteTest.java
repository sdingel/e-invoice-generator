package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CancellationNoteTest {

    private static final LocalDate CANCELLATION_DATE = LocalDate.of(2026, 12, 1);
    private static final String ORIGINAL_NUMBER = "302";
    private static final LocalDate ORIGINAL_DATE = LocalDate.of(2026, 11, 2);

    @Test
    void defaultSaysThatItIsSetOffAgainstTheCorrectedInvoice() {
        assertThat(new CancellationNote(null).format(CANCELLATION_DATE, ORIGINAL_NUMBER, ORIGINAL_DATE, DisplayFormat.defaults()))
                .isEqualTo("Wird mit der korrigierten Rechnung verrechnet.");
    }

    @Test
    void replacesAllPlaceholdersInTheDateFormat() {
        DisplayFormat format = new DisplayFormat("yyyy-MM-dd", null, null, null, null, null, null, null);
        CancellationNote note = new CancellationNote(
                "Cancelled on {invoiceDate}: invoice {precedingInvoiceNumber} of {precedingInvoiceDate}.");

        assertThat(note.format(CANCELLATION_DATE, ORIGINAL_NUMBER, ORIGINAL_DATE, format))
                .isEqualTo("Cancelled on 2026-12-01: invoice 302 of 2026-11-02.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bis {dueDate}", "{paymentTermDays} Tage", "Rechnung {number}"})
    void rejectsUnknownPlaceholders(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new CancellationNote(template))
                .withMessageContaining("unknown placeholder in cancellation note")
                .withMessageContaining("known: {invoiceDate}, {precedingInvoiceDate}, {precedingInvoiceNumber}");
    }

    @Test
    void rejectsABlankNote() {
        assertThatIllegalArgumentException().isThrownBy(() -> new CancellationNote(" "))
                .withMessageContaining("cancellation note must not be blank");
    }
}
