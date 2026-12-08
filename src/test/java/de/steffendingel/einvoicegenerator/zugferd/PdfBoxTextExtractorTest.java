package de.steffendingel.einvoicegenerator.zugferd;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;

class PdfBoxTextExtractorTest {

    private final PdfTextExtractor extractor = new PdfBoxTextExtractor();

    @Test
    void extractsTheTextOfAllPages() throws Exception {
        String text = extractor.extractText(TimesheetPdfs.plain(2));

        assertThat(text).contains("Stundennachweis 10/2026 - Seite 1").contains("Stundennachweis 10/2026 - Seite 2");
    }

    @Test
    void theCheckedInTimesheetHasATotalLine() throws Exception {
        // for reading the hours from it (#127), e.g. in ExecutableJarIT
        assertThat(extractor.extractText(PdfTestSupport.timesheet())).contains("Summe 37:30");
    }

    @Test
    void aPdfWithoutTextGivesABlankText() throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);

            assertThat(extractor.extractText(out.toByteArray())).isBlank();
        }
    }

    @Test
    void reportsAPasswordProtectedPdf() throws IOException {
        byte[] pdf = TimesheetPdfs.passwordProtected();

        assertThatThrownBy(() -> extractor.extractText(pdf)).isInstanceOf(InvoiceValidationException.class)
                .hasMessage("the PDF is password-protected");
    }

    @Test
    void reportsADamagedPdf() {
        byte[] pdf = "%PDF-1.7 damaged".getBytes(StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> extractor.extractText(pdf)).isInstanceOf(InvoiceValidationException.class)
                .hasMessageStartingWith("the PDF cannot be read: ");
    }
}
