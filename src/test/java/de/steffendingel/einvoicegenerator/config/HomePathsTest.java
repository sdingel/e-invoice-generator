package de.steffendingel.einvoicegenerator.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class HomePathsTest {

    // absolute on every system; Path.of("/home/test") alone has no drive letter on Windows
    private static final Path HOME = Path.of("/home/test").toAbsolutePath();
    private static final Path BASE = Path.of("/work").toAbsolutePath();

    @Test
    void tildeIsTheHomeDirectory() {
        assertThat(HomePaths.resolve("~", HOME, BASE)).isEqualTo(HOME);
        assertThat(HomePaths.resolve("~/", HOME, BASE)).isEqualTo(HOME);
        assertThat(HomePaths.resolve("~\\", HOME, BASE)).isEqualTo(HOME);
    }

    @Test
    void bothSlashesAfterTheTildeReferToTheHomeDirectoryOnEverySystem() {
        assertThat(HomePaths.resolve("~/rechnungen/config", HOME, BASE)).isEqualTo(HOME.resolve("rechnungen/config"));
        assertThat(HomePaths.resolve("~\\rechnungen", HOME, BASE)).isEqualTo(HOME.resolve("rechnungen"));
    }

    @Test
    void otherPathsReferToTheBaseDirectory() {
        assertThat(HomePaths.resolve("out", HOME, BASE)).isEqualTo(BASE.resolve("out"));
        assertThat(HomePaths.resolve("~other/out", HOME, BASE)).isEqualTo(BASE.resolve("~other/out"));
        Path absolute = Path.of("/elsewhere").toAbsolutePath();
        assertThat(HomePaths.resolve(absolute.toString(), HOME, BASE)).isEqualTo(absolute);
    }
}
