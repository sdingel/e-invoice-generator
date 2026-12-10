package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Checks the third-party sources ZIP {@code target/e-invoice-generator-<version>-third-party-sources.zip}, the
 * second download of a release: it contains the source code of every LGPL and GPL component of the application
 * download, for exactly the shipped versions, and its {@code README.txt} names its files. Runs after the package
 * phase (maven-failsafe-plugin), because the build creates the ZIP there. See "Licenses" in docs/architecture.md.
 */
class ThirdPartySourcesZipIT {

    private static final Path DIST = Path.of("target", "dist");
    private static final Path SOURCES = Path.of("target", "third-party-sources");
    private static final String NAME = "e-invoice-generator-" + AppInfo.VERSION + "-third-party-sources";
    private static final Path ZIP = Path.of("target", NAME + ".zip");

    /** Library line of THIRD-PARTY.txt: "(License) (License) Name (groupId:artifactId:version - URL)" */
    private static final Pattern THIRD_PARTY_LINE = Pattern.compile(
            "(?m)^\\s*((?:\\([^()]+\\)\\s*)+)[^\\n]*\\(([^\\s:()]+):([^\\s:()]+):([^\\s()]+) - ");
    private static final Pattern LICENSE = Pattern.compile("\\(([^()]+)\\)");

    /** A FreeFont sources archive as published on ftp.gnu.org, e.g. freefont-sfd-20100919.tar.gz */
    private static final Pattern FREEFONT_ARCHIVE = Pattern.compile("freefont-(sfd|src)-\\d{8}\\.tar\\.gz");

    /**
     * SHA-256 of FreeSans.ttf of GNU FreeFont 20100919 (freefont-ttf-20100919.tar.gz on ftp.gnu.org), whose
     * sources are {@code freefont.file} in pom.xml. Mustang ships this font unchanged.
     */
    private static final String FREESANS_20100919_SHA256 =
            "70bf37038a48f18d21c161f14acd249467949f73bc85a25d3a6321fe6a461d65";

    /** All files (not directories) below {@code root}, as relative paths with "/". */
    private static Set<String> files(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            return paths.filter(Files::isRegularFile)
                    .map(file -> root.relativize(file).toString().replace(root.getFileSystem().getSeparator(), "/"))
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    /**
     * The JAR names (artifactId-version.jar) of the libraries in THIRD-PARTY.txt that are licensed only under
     * the LGPL or GPL, i.e. without another license to choose (veraPDF is also MPL-2.0).
     */
    private static Set<String> copyleftOnlyLibraries() throws IOException {
        Set<String> jars = new TreeSet<>();
        Matcher line = THIRD_PARTY_LINE.matcher(Files.readString(DIST.resolve("THIRD-PARTY.txt")));
        while (line.find()) {
            List<String> licenses = LICENSE.matcher(line.group(1)).results().map(result -> result.group(1)).toList();
            if (licenses.stream().allMatch(license -> license.matches("L?GPL-.*"))) {
                jars.add(line.group(3) + "-" + line.group(4) + ".jar");
            }
        }
        return jars;
    }

    @Test
    void containsExactlyTheFilesOfTheStagingDirectoryBelowTheTopLevelDirectory() throws IOException {
        try (FileSystem zip = FileSystems.newFileSystem(ZIP); Stream<Path> entries = Files.list(zip.getPath("/"))) {
            assertThat(entries.map(entry -> entry.getFileName().toString().replaceFirst("/$", "")))
                    .containsExactly(NAME);
            Set<String> inZip = files(zip.getPath("/", NAME));
            assertThat(inZip).contains("README.txt").isEqualTo(files(SOURCES));
            for (String file : inZip) {
                assertThat(zip.getPath("/", NAME, file)).as(file).hasSameBinaryContentAs(SOURCES.resolve(file));
            }
        }
    }

    @Test
    void containsTheSourcesJarOfEveryLgplAndGplLibrary() throws IOException {
        Set<String> libraries = copyleftOnlyLibraries();

        assertThat(libraries).as("LGPL/GPL libraries in THIRD-PARTY.txt").isNotEmpty();
        assertThat(libraries).allSatisfy(jar -> {
            assertThat(DIST.resolve("lib").resolve(jar)).as("shipped library").exists();
            assertThat(SOURCES.resolve(jar.replaceFirst("\\.jar$", "-sources.jar")))
                    .as("sources JAR of %s (add its group ID to the execution copy-third-party-sources in pom.xml)",
                            jar)
                    .exists();
        });
        try (Stream<Path> files = Files.list(SOURCES)) {
            assertThat(files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith("-sources.jar")))
                    .as("only the sources JARs of LGPL/GPL libraries")
                    .allSatisfy(name -> assertThat(libraries).contains(name.replaceFirst("-sources\\.jar$", ".jar")));
        }
    }

    @Test
    void containsTheFreeFontSourcesOfTheFreeSansInMustang() throws IOException, NoSuchAlgorithmException {
        try (Stream<Path> files = Files.list(SOURCES)) {
            assertThat(files.map(file -> file.getFileName().toString())
                    .filter(name -> FREEFONT_ARCHIVE.matcher(name).matches())).containsExactly("freefont-sfd-20100919.tar.gz");
        }

        Path mustang;
        try (Stream<Path> files = Files.list(DIST.resolve("lib"))) {
            mustang = files.filter(file -> file.getFileName().toString().matches("library-\\d.*\\.jar"))
                    .findFirst().orElseThrow();
        }
        byte[] font;
        try (JarFile jar = new JarFile(mustang.toFile()); InputStream in = jar.getInputStream(jar.getEntry("FreeSans.ttf"))) {
            font = in.readAllBytes();
        }
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(font)))
                .as("FreeSans.ttf in %s is no longer the one of GNU FreeFont 20100919: find the FreeFont release it"
                        + " comes from and update freefont.file and freefont.sha256 in pom.xml, licenses/SOURCES.txt,"
                        + " licenses/mustang-fonts.txt and this test", mustang.getFileName())
                .isEqualTo(FREESANS_20100919_SHA256);
    }

    @Test
    void readmeNamesItsFilesAndIsFiltered() throws IOException {
        String readme = Files.readString(SOURCES.resolve("README.txt"));

        assertThat(readme).startsWith("Source code of third-party components of " + AppInfo.nameAndVersion() + "\n")
                .doesNotContain("@").doesNotContain("\r");
        assertThat(files(SOURCES)).allSatisfy(file -> {
            if (!file.equals("README.txt")) {
                assertThat(readme).as("README.txt names %s", file).containsPattern("(?m)^" + Pattern.quote(file) + "$");
            }
        });
        Matcher named = Pattern.compile("(?m)^(\\S+\\.(?:jar|tar\\.gz))$").matcher(readme);
        while (named.find()) {
            assertThat(SOURCES.resolve(named.group(1))).as("file named in README.txt").exists();
        }
    }

    @Test
    void downloadNamesTheSourcesZip() throws IOException {
        assertThat(DIST.resolve("README.txt")).content().contains(NAME + ".zip");
        assertThat(DIST.resolve("licenses/SOURCES.txt")).content()
                .contains("e-invoice-generator-<version>-third-party-sources.zip")
                .contains("freefont-sfd-20100919.tar.gz");
    }
}
