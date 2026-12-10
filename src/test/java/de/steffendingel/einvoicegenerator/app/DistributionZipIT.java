package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Checks the distribution ZIP {@code target/e-invoice-generator-<version>.zip}: everything lies below one
 * top-level directory named like the ZIP, it contains exactly the files of the staging directory
 * {@code target/dist/}, and the Linux start script is executable. Runs after the package phase
 * (maven-failsafe-plugin), because the build creates the ZIP there. See "Build and packaging" in
 * docs/architecture.md.
 */
class DistributionZipIT {

    private static final Path DIST = Path.of("target", "dist");
    private static final String NAME = "e-invoice-generator-" + AppInfo.VERSION;
    private static final Path ZIP = Path.of("target", NAME + ".zip");

    /** Opens the ZIP with the Unix permissions of its entries (zipfs, Java 14 and newer). */
    private static FileSystem openZip() throws IOException {
        return FileSystems.newFileSystem(ZIP, Map.of("enablePosixFileAttributes", "true"));
    }

    /** All files (not directories) below {@code root}, as relative paths with "/". */
    private static Set<String> files(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                    .map(file -> root.relativize(file).toString().replace(root.getFileSystem().getSeparator(), "/"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    @Test
    void everyEntryLiesBelowTheTopLevelDirectory() throws IOException {
        try (FileSystem zip = openZip(); Stream<Path> entries = Files.list(zip.getPath("/"))) {
            assertThat(entries.map(entry -> entry.getFileName().toString().replaceFirst("/$", "")))
                    .containsExactly(NAME);
        }
    }

    @Test
    void containsExactlyTheFilesOfTheStagingDirectory() throws IOException {
        try (FileSystem zip = openZip()) {
            Set<String> inZip = files(zip.getPath("/", NAME));

            assertThat(inZip).contains("e-invoice-generator", "e-invoice-generator.cmd", "README.txt",
                    "lib/" + NAME + ".jar");
            assertThat(inZip).isEqualTo(files(DIST));
            for (String file : inZip) {
                assertThat(zip.getPath("/", NAME, file)).as(file).hasSameBinaryContentAs(DIST.resolve(file));
            }
        }
    }

    @Test
    void linuxStartScriptIsExecutable() throws IOException {
        try (FileSystem zip = openZip()) {
            assertThat(Files.getPosixFilePermissions(zip.getPath("/", NAME, "e-invoice-generator")))
                    .contains(PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.GROUP_EXECUTE,
                            PosixFilePermission.OTHERS_EXECUTE);
            assertThat(Files.getPosixFilePermissions(zip.getPath("/", NAME, "README.txt")))
                    .doesNotContain(PosixFilePermission.OWNER_EXECUTE);
        }
    }
}
