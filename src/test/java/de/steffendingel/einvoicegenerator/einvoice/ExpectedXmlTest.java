package de.steffendingel.einvoicegenerator.einvoice;

import static org.assertj.core.api.Assertions.assertThat;

import de.steffendingel.einvoicegenerator.model.References;
import de.steffendingel.einvoicegenerator.model.TestData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Compares the XML of the example invoice without references with the expected file, so that every change
 * to the XML (own code or a Mustang update) shows up as a concrete diff.
 *
 * <p>After an intended change, the expected file is rewritten with
 * {@code mvn test -Dtest=ExpectedXmlTest -DupdateExpectedXml=true}; review it with {@code git diff} and
 * commit it.
 */
class ExpectedXmlTest {

    static final Path EXPECTED = Path.of("src/test/resources/einvoice/expected-invoice.xml");

    private static final String UPDATE_PROPERTY = "updateExpectedXml";

    @Test
    void xmlMatchesTheExpectedFile() throws Exception {
        // fixed bytes as timesheet: a real PDF contains its creation date and would change on every run
        byte[] generated = new ZugferdXmlGenerator().generateXml(TestData.invoice(References.NONE),
                List.of(ZugferdXmlGeneratorTest.TIMESHEET));
        String actual = normalize(new String(generated, StandardCharsets.UTF_8));

        if (Boolean.getBoolean(UPDATE_PROPERTY)) {
            Files.createDirectories(EXPECTED.getParent());
            Files.writeString(EXPECTED, actual, StandardCharsets.UTF_8);
        }

        String expected = normalize(Files.readString(EXPECTED, StandardCharsets.UTF_8));
        assertThat(actual)
                .as("XML differs from %s, %s; after an intended change, rewrite it with -D%s=true and review it"
                        + " with git diff", EXPECTED, firstDifference(expected, actual), UPDATE_PROPERTY)
                .isEqualTo(expected);
    }

    /** Line endings as LF, so the comparison does not depend on the platform or a Git checkout setting. */
    private static String normalize(String xml) {
        return xml.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** The first differing line, so it can be found without comparing both complete texts. */
    private static String firstDifference(String expected, String actual) {
        String[] expectedLines = expected.split("\n", -1);
        String[] actualLines = actual.split("\n", -1);
        for (int i = 0; i < Math.max(expectedLines.length, actualLines.length); i++) {
            String expectedLine = i < expectedLines.length ? expectedLines[i].strip() : "(end of file)";
            String actualLine = i < actualLines.length ? actualLines[i].strip() : "(end of file)";
            if (!expectedLine.equals(actualLine)) {
                return "first at line " + (i + 1) + ": expected \"" + expectedLine + "\" but was \"" + actualLine + "\"";
            }
        }
        return "only in whitespace";
    }
}
