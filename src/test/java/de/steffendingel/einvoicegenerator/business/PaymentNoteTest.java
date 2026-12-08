package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentNoteTest {

    private static final LocalDate INVOICE_DATE = LocalDate.of(2026, 11, 2);
    private static final LocalDate DUE_DATE = LocalDate.of(2026, 12, 2);

    @Test
    void defaultIsZahlbarBisWithTheDueDate() {
        assertThat(new PaymentNote(null).format(INVOICE_DATE, DUE_DATE, 30, DisplayFormat.defaults()))
                .isEqualTo("Ich bitte um Überweisung des Rechnungsbetrags bis zum 02.12.2026"
                        + " auf das angegebene Konto.");
    }

    @Test
    void replacesAllPlaceholdersInTheDateFormat() {
        DisplayFormat format = new DisplayFormat("yyyy-MM-dd", null, null, null, null, null, null, null);
        PaymentNote note = new PaymentNote("Invoice of {invoiceDate}, payable within {paymentTermDays} days, by {dueDate}.");

        assertThat(note.format(INVOICE_DATE, DUE_DATE, 30, format))
                .isEqualTo("Invoice of 2026-11-02, payable within 30 days, by 2026-12-02.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Bis {due}", "Bis {dueDate:dd.MM.yy}", "Bis {period}"})
    void rejectsUnknownPlaceholders(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentNote(template))
                .withMessageContaining("unknown placeholder in payment note")
                .withMessageContaining("known: {dueDate}, {invoiceDate}, {paymentTermDays}");
    }

    @Test
    void rejectsABlankNote() {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentNote(" "))
                .withMessageContaining("payment note must not be blank");
    }
}
