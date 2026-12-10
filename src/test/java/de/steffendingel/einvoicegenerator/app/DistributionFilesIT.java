package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Checks the files of the download next to {@code lib/} that are not about licenses: {@code README.txt} and
 * the examples. Runs after the package phase (maven-failsafe-plugin), because the build copies them to
 * {@code target/dist/}. The license files are checked in {@link LicenseFilesIT}.
 */
class DistributionFilesIT {

    private static final Path DIST = Path.of("target", "dist");

    @Test
    void readmeIsFilteredWithNameVersionAndUrl() throws IOException {
        String readme = Files.readString(DIST.resolve("README.txt"));

        assertThat(readme).startsWith(AppInfo.nameAndVersion() + "\n" + AppInfo.URL + "\n")
                .contains(AppInfo.URL + "/blob/main/README.md")
                .doesNotContain("@project.")
                .doesNotContain("\r");
    }

    @Test
    void readmeNamesExistingFiles() throws IOException {
        String readme = Files.readString(DIST.resolve("README.txt"));

        for (String file : new String[] {"e-invoice-generator", "e-invoice-generator.cmd", "lib/", "examples/config/",
                "examples/templates/", "LICENSE", "NOTICE", "THIRD-PARTY.txt", "licenses/"}) {
            assertThat(readme).as("README.txt names %s", file).contains(file);
            assertThat(DIST.resolve(file)).as("named in README.txt").exists();
        }
    }

    @Test
    void exampleConfigurationIsShippedUnchanged() {
        for (String file : new String[] {"settings.yaml", "customers.yaml"}) {
            assertThat(DIST.resolve("examples/config").resolve(file)).hasSameBinaryContentAs(
                    Path.of("examples/config").resolve(file));
        }
    }

    @Test
    void builtInTemplateIsShippedUnchangedAsExample() {
        assertThat(DIST.resolve("examples/templates/invoice.ftlh"))
                .hasSameBinaryContentAs(Path.of("src/main/resources/templates/invoice.ftlh"));
    }
}
