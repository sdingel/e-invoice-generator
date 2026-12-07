package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.format.DisplayFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PaymentReferenceTest {

    private static final LocalDate INVOICE_DATE = LocalDate.of(2026, 11, 2);

    @Test
    void defaultIsRechnungWithNumberAndDate() {
        assertThat(new PaymentReference(null).format("302", INVOICE_DATE, DisplayFormat.defaults()))
                .isEqualTo("Rechnung 302 vom 02.11.2026");
    }

    @Test
    void replacesAllPlaceholdersInTheDateFormat() {
        DisplayFormat format = new DisplayFormat("yyyy-MM-dd", null, null, null, null, null, null, null);

        assertThat(new PaymentReference("Invoice {invoiceNumber} of {invoiceDate}").format("302", INVOICE_DATE, format))
                .isEqualTo("Invoice 302 of 2026-11-02");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Rechnung {number}", "Rechnung {invoiceNumber} vom {dueDate}", "{invoiceDate:dd.MM.}"})
    void rejectsUnknownPlaceholders(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentReference(template))
                .withMessageContaining("unknown placeholder in payment reference")
                .withMessageContaining("known: {invoiceDate}, {invoiceNumber}");
    }

    @Test
    void rejectsABlankReference() {
        assertThatIllegalArgumentException().isThrownBy(() -> new PaymentReference(" "))
                .withMessageContaining("payment reference must not be blank");
    }
}
