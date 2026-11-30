package de.steffendingel.einvoicegenerator.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import de.steffendingel.einvoicegenerator.InvoiceCalculator;
import de.steffendingel.einvoicegenerator.model.BillingPeriod;
import de.steffendingel.einvoicegenerator.model.Customer;
import de.steffendingel.einvoicegenerator.model.Invoice;
import de.steffendingel.einvoicegenerator.model.InvoiceRequest;
import de.steffendingel.einvoicegenerator.model.TestData;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FileNameTemplateTest {

    @Test
    void defaultMatchesTheAgreedFormat() {
        assertThat(new FileNameTemplate(null).fileName(TestData.invoice()))
                .isEqualTo("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf");
    }

    @Test
    void dryRunHasTheSuffixBeforeTheExtension() {
        assertThat(new FileNameTemplate(null).dryRunFileName(TestData.invoice()))
                .isEqualTo("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10-dry-run.pdf");
        assertThat(new FileNameTemplate("Rechnung {number}.PDF").dryRunFileName(TestData.invoice()))
                .isEqualTo("Rechnung 302-dry-run.PDF");
        assertThat(new FileNameTemplate("Rechnung {number}").dryRunFileName(TestData.invoice()))
                .isEqualTo("Rechnung 302-dry-run.pdf");
    }

    @Test
    void recognizesDryRunsByTheirName() {
        assertThat(FileNameTemplate.isDryRun("Rechnung 302-dry-run.pdf")).isTrue();
        assertThat(FileNameTemplate.isDryRun("Rechnung 302-dry-run.PDF")).isTrue();
        assertThat(FileNameTemplate.isDryRun("Rechnung 302.pdf")).isFalse();
        assertThat(FileNameTemplate.isDryRun("Rechnung 302-dry-run.pdf.tmp")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Rechnung {number}-dry-run.pdf", "Rechnung {number}-DRY-RUN.PDF", "Rechnung {number}-dry-run"})
    void rejectsATemplateThatLooksLikeADryRun(String template) {
        assertThatIllegalArgumentException().isThrownBy(() -> new FileNameTemplate(template))
                .withMessageContaining("-dry-run.pdf");
    }

    @Test
    void patternsAlsoMatchDryRunsSoTheArchiveHasToFilterThem() {
        String dryRun = "2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10-dry-run.pdf";

        assertThat(new FileNameTemplate(null).patternForNumber("302").matcher(dryRun).matches()).isTrue();
    }

    @Test
    void canBeChangedForOtherLanguages() {
        FileNameTemplate english = new FileNameTemplate("{invoiceDate} {customerName} Invoice {number} for {period}");

        assertThat(english.fileName(TestData.invoice())).isEqualTo("2026-11-02 Beispiel GmbH Invoice 302 for 2026-10.pdf");
    }

    @Test
    void usesTheNameIfThereIsNoShortName() {
        Customer customer = withName(TestData.customer(), "Beispiel GmbH", null);

        assertThat(new FileNameTemplate("{customerShortName} {number}").fileName(TestData.invoice(customer)))
                .isEqualTo("Beispiel GmbH 302.pdf");
    }

    @Test
    void replacesCharactersThatAreNotAllowedInFileNames() {
        Customer customer = withName(TestData.customer(), "A/B: \"C\" <D>", null);

        assertThat(new FileNameTemplate("{customerShortName} {number}").fileName(TestData.invoice(customer)))
                .isEqualTo("A-B- -C- -D- 302.pdf");
    }

    @Test
    void takesTheMonthInWhichTheBillingPeriodStarts() {
        InvoiceRequest request = new InvoiceRequest(TestData.customer(),
                new BillingPeriod(LocalDate.of(2026, 9, 15), LocalDate.of(2026, 10, 14)),
                BigDecimal.TEN, LocalDate.of(2026, 10, 20), null);
        Invoice invoice = new InvoiceCalculator(TestData.seller()).calculate(request, "303");

        assertThat(new FileNameTemplate("{number} {period}").fileName(invoice)).isEqualTo("303 2026-09.pdf");
    }

    @Test
    void rejectsUnknownPlaceholders() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FileNameTemplate("{number} {customer} {datum}"))
                .withMessageContaining("{customer}, {datum}")
                .withMessageContaining("known: {customerId}");
    }

    @Test
    void requiresTheInvoiceNumber() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FileNameTemplate("{invoiceDate} {customerShortName}"))
                .withMessageContaining("{number}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{period}/{number}", "Rechnungen\\{number}", "{number}: {customerName}", "Rechnung?{number}",
            "\"{number}\"", "{number} <{period}>", "{number}|{period}", "{number}*", "{number}\t{period}"})
    void rejectsCharactersThatAreNotAllowedInFileNamesInTheFixedText(String template) {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new FileNameTemplate(template))
                .withMessageContaining("file name template must not contain")
                .withMessageContaining("no subdirectories");
    }

    @Test
    void patternFindsOtherInvoicesOfTheSameCustomerAndPeriod() {
        FileNameTemplate template = new FileNameTemplate(null);
        var pattern = template.patternFor(TestData.customer(), TestData.invoice().period());

        assertThat(pattern.matcher("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf").matches()).isTrue();
        assertThat(pattern.matcher("2026-12-01 Max Mustermann Beispielkunde Rechnung 310 für 2026-10.pdf").matches()).isTrue();
        assertThat(pattern.matcher("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-09.pdf").matches()).isFalse();
        assertThat(pattern.matcher("2026-11-02 Max Mustermann Anderer Kunde Rechnung 302 für 2026-10.pdf").matches()).isFalse();
    }

    @Test
    void patternFindsInvoicesWithTheSameNumberOnly() {
        var pattern = new FileNameTemplate(null).patternForNumber("302");

        assertThat(pattern.matcher("2026-11-02 Max Mustermann Beispielkunde Rechnung 302 für 2026-10.pdf").matches()).isTrue();
        assertThat(pattern.matcher("2027-01-05 Max Mustermann Anderer Kunde Rechnung 302 für 2026-12.pdf").matches()).isTrue();
        assertThat(pattern.matcher("2026-11-02 Max Mustermann Beispielkunde Rechnung 3020 für 2026-10.pdf").matches()).isFalse();
        assertThat(pattern.matcher("2026-11-02 Max Mustermann Beispielkunde Rechnung 30 für 2026-10.pdf").matches()).isFalse();
    }

    private static Customer withName(Customer c, String name, String shortName) {
        return new Customer(c.id(), name, shortName, c.address(), c.vatId(), c.email(), c.hourlyRate(),
                c.paymentTermDays(), c.itemText(), c.references(), Map.of());
    }
}
