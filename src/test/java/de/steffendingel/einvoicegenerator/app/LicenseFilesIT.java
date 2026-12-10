package de.steffendingel.einvoicegenerator.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Checks the license files of the download next to {@code lib/}: the NOTICE files of all libraries are in
 * {@code NOTICE}, every library is in {@code THIRD-PARTY.txt}, and {@code licenses/} is complete.
 * Runs after the package phase (maven-failsafe-plugin), because it reads the library JARs in
 * {@code target/dist/lib/}. See "Licenses" in docs/architecture.md.
 */
class LicenseFilesIT {

    private static final Path DIST = Path.of("target", "dist");
    private static final Path LIB = DIST.resolve("lib");
    private static final Path LICENSES = DIST.resolve("licenses");
    private static final String OWN_JAR = "e-invoice-generator-" + AppInfo.VERSION + ".jar";

    /** A NOTICE file at any place in a JAR, e.g. META-INF/NOTICE, META-INF/NOTICE.md, NOTICE */
    private static final Pattern NOTICE_ENTRY = Pattern.compile("(^|/)NOTICE[^/]*$");
    /** Library name of a JAR: its file name without version, classifier and extension */
    private static final Pattern LIBRARY_NAME = Pattern.compile("^(.+?)-\\d.*\\.jar$");
    /** Separator line between the sections of NOTICE */
    private static final Pattern SECTION_SEPARATOR = Pattern.compile("(?m)^-{20,}$");
    /** Library line of THIRD-PARTY.txt: "(License) Name (groupId:artifactId:version - URL)" */
    private static final Pattern THIRD_PARTY_COORDINATES = Pattern.compile("\\(([^\\s:()]+):([^\\s:()]+):([^\\s()]+) - ");

    private static List<Path> libraryJars() throws IOException {
        try (Stream<Path> files = Files.list(LIB)) {
            return files.filter(file -> file.getFileName().toString().endsWith(".jar"))
                    .filter(file -> !file.getFileName().toString().equals(OWN_JAR))
                    .sorted()
                    .toList();
        }
    }

    private static String libraryName(Path jar) {
        Matcher matcher = LIBRARY_NAME.matcher(jar.getFileName().toString());
        assertThat(matcher.matches()).as("JAR name with version: %s", jar).isTrue();
        return matcher.group(1);
    }

    /** Whitespace does not count: the copy in NOTICE may differ in line endings and indentation. */
    private static String normalized(String text) {
        return String.join(" ", text.strip().split("\\s+"));
    }

    /** Libraries whose JAR contains a NOTICE text, and where to find it (JAR and entry) for the error message. */
    private record NoticeSource(Set<String> libraries, List<String> files) {}

    /** The NOTICE texts of all library JARs (normalized), each with the libraries that contain it. */
    private static Map<String, NoticeSource> noticesInJars() throws IOException {
        Map<String, NoticeSource> notices = new LinkedHashMap<>();
        for (Path jar : libraryJars()) {
            try (JarFile jarFile = new JarFile(jar.toFile())) {
                for (JarEntry entry : jarFile.stream().toList()) {
                    if (NOTICE_ENTRY.matcher(entry.getName()).find()) {
                        String text;
                        try (InputStream in = jarFile.getInputStream(entry)) {
                            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        }
                        NoticeSource source = notices.computeIfAbsent(normalized(text),
                                key -> new NoticeSource(new TreeSet<>(), new ArrayList<>()));
                        source.libraries().add(libraryName(jar));
                        source.files().add(jar.getFileName() + "!/" + entry.getName());
                    }
                }
            }
        }
        return notices;
    }

    /**
     * The sections of NOTICE after the introduction (normalized text), each with the libraries named in its
     * heading. A section is: separator line, "Libraries: a, b", separator line, text.
     */
    private static Map<String, Set<String>> noticesInNoticeFile() throws IOException {
        String[] parts = SECTION_SEPARATOR.split(Files.readString(DIST.resolve("NOTICE")));
        assertThat(parts.length % 2).as("NOTICE: every section has a heading between two separator lines").isEqualTo(1);
        Map<String, Set<String>> sections = new TreeMap<>();
        for (int i = 1; i < parts.length; i += 2) {
            String heading = parts[i].strip();
            assertThat(heading).as("heading of a section in NOTICE").startsWith("Libraries: ");
            Set<String> libraries = Stream.of(heading.substring("Libraries: ".length()).split(","))
                    .map(String::strip).collect(Collectors.toCollection(TreeSet::new));
            Set<String> previous = sections.put(normalized(parts[i + 1]), libraries);
            assertThat(previous).as("NOTICE contains this section twice:%n%s", parts[i + 1]).isNull();
        }
        return sections;
    }

    @Test
    void noticeContainsTheNoticeFilesOfAllLibraries() throws IOException {
        Map<String, NoticeSource> inJars = noticesInJars();
        Map<String, Set<String>> inNoticeFile = noticesInNoticeFile();

        List<String> problems = new ArrayList<>();
        inJars.forEach((text, source) -> {
            Set<String> named = inNoticeFile.get(text);
            if (named == null) {
                problems.add("Missing in src/dist/NOTICE (or changed by an update): " + source.files().get(0)
                        + ", in " + source.libraries() + ":\n" + text);
            } else if (!named.equals(source.libraries())) {
                problems.add("Section of src/dist/NOTICE names " + named + ", but it is in the JARs of "
                        + source.libraries() + ":\n" + text);
            }
        });
        inNoticeFile.forEach((text, libraries) -> {
            if (!inJars.containsKey(text)) {
                problems.add("Section of src/dist/NOTICE for " + libraries + " is in no library JAR (any more):\n" + text);
            }
        });
        assertThat(problems).as("Update src/dist/NOTICE, see \"Licenses\" in docs/architecture.md").isEmpty();
    }

    @Test
    void thirdPartyOverviewListsEveryLibrary() throws IOException {
        Set<String> listed = new TreeSet<>();
        Matcher matcher = THIRD_PARTY_COORDINATES.matcher(Files.readString(DIST.resolve("THIRD-PARTY.txt")));
        while (matcher.find()) {
            listed.add(matcher.group(2) + "-" + matcher.group(3)); // artifactId-version, the JAR name
        }

        assertThat(libraryJars()).isNotEmpty().allSatisfy(jar -> {
            String name = jar.getFileName().toString().replaceFirst("\\.jar$", "");
            // With a classifier (jline-4.7.1-jdk11) the JAR name continues after the version
            assertThat(listed).as("THIRD-PARTY.txt lists %s", jar.getFileName())
                    .anyMatch(entry -> name.equals(entry) || name.startsWith(entry + "-"));
        });
    }

    @Test
    void licensesDirectoryContainsTheFilesItsReadmeNames() throws IOException {
        String readme = Files.readString(LICENSES.resolve("README.txt"));
        Set<String> files;
        try (Stream<Path> list = Files.list(LICENSES)) {
            files = list.map(file -> file.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new));
        }

        assertThat(files).contains("Apache-2.0.txt", "MPL-2.0.txt", "LGPL-2.1.txt", "GPL-3.0.txt", "OFL-1.1.txt",
                "SOURCES.txt");
        assertThat(files).allSatisfy(file -> {
            if (!file.equals("README.txt")) {
                assertThat(readme).as("licenses/README.txt names %s", file).containsPattern("(?m)^" + Pattern.quote(file) + " ");
            }
        });
        Matcher named = Pattern.compile("(?m)^([\\w.-]+\\.txt) ").matcher(readme);
        while (named.find()) {
            assertThat(files).as("file named in licenses/README.txt").contains(named.group(1));
        }
    }

    @Test
    void ownLicenseIsShippedAndTheSameAsTheApacheLicenseText() {
        assertThat(DIST.resolve("LICENSE")).hasSameTextualContentAs(Path.of("LICENSE"));
        assertThat(LICENSES.resolve("Apache-2.0.txt")).hasSameTextualContentAs(Path.of("LICENSE"));
    }
}
