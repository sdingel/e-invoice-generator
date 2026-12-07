package de.steffendingel.einvoicegenerator.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class PdfTest {

    @Test
    void recognizesAPdfByItsHeader() {
        assertThat(Pdf.isPdf("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))).isTrue();
        assertThat(Pdf.isPdf("%PDF".getBytes(StandardCharsets.US_ASCII))).isFalse();
        assertThat(Pdf.isPdf("<?xml".getBytes(StandardCharsets.US_ASCII))).isFalse();
        assertThat(Pdf.isPdf(new byte[0])).isFalse();
    }
}
