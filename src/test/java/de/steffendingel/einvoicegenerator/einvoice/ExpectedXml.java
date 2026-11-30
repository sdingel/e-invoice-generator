package de.steffendingel.einvoicegenerator.einvoice;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Compares a generated XML with an expected file in {@code src/test/resources/expected-xml/}, so that every
 * change to the XML (own code or a Mustang update) shows up as a concrete diff.
 *
 * <p>The complete files are compared as one string, so that IDEs show the difference as a diff. Every run
 * writes the actual XML to {@code target/actual-xml/} under the same file name; if a change is intended, it
 * is copied over the expected file and committed.
 */
public final class ExpectedXml {

    private static final Path EXPECTED_DIRECTORY = Path.of("src/test/resources/expected-xml");
    private static final Path ACTUAL_DIRECTORY = Path.of("target/actual-xml");

    private ExpectedXml() {
    }

    public static void assertMatches(byte[] xml, String fileName) throws IOException {
        String actual = normalize(new String(xml, StandardCharsets.UTF_8));
        Path actualFile = ACTUAL_DIRECTORY.resolve(fileName);
        Files.createDirectories(ACTUAL_DIRECTORY);
        Files.writeString(actualFile, actual, StandardCharsets.UTF_8);

        Path expectedFile = EXPECTED_DIRECTORY.resolve(fileName);
        String expected = Files.exists(expectedFile)
                ? normalize(Files.readString(expectedFile, StandardCharsets.UTF_8))
                : "";
        assertThat(actual)
                .as("XML differs from %s; if the change is intended: cp %s %s", expectedFile, actualFile, expectedFile)
                .isEqualTo(expected);
    }

    /** Line endings as LF, so the comparison does not depend on the platform or a Git checkout setting. */
    private static String normalize(String xml) {
        return xml.replace("\r\n", "\n").replace('\r', '\n');
    }
}
