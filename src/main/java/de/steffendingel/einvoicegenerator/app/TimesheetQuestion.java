package de.steffendingel.einvoicegenerator.app;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;
import de.steffendingel.einvoicegenerator.api.InvoiceValidationException;
import de.steffendingel.einvoicegenerator.api.Pdf;
import de.steffendingel.einvoicegenerator.business.Customer;
import de.steffendingel.einvoicegenerator.business.TimesheetSelection;
import de.steffendingel.einvoicegenerator.format.DisplayFormat;
import de.steffendingel.einvoicegenerator.zugferd.PdfTextExtractor;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The question for the timesheet in the invoice dialog (#116).
 *
 * <p>If a directory of timesheets is configured ({@code timesheet.directory} of the customer, otherwise
 * {@code timesheetDir} of {@code settings.yaml}), the matching PDF files of that directory (not of its subdirectories)
 * are listed, newest first (last modified), at most {@value #MAX_LISTED_FILES}. Enter takes the newest one, a number
 * another one, and a path can still be entered. Without a directory, or if no file matches, the path is asked.
 *
 * <p>Then it checks, with warnings that have to be confirmed (otherwise it is asked again): that a path entered by
 * hand matches the file name pattern of the customer, and that the text of the timesheet contains every text of
 * {@code mustContain}. The text is extracted once, for {@code mustContain} and for the hours
 * ({@code hoursPattern}, see {@link HoursQuestion}), and only if one of them is configured. Whether the pages can be appended (e.g. not password-protected, PDF/A-compatible) is checked
 * when the invoice is created.
 */
final class TimesheetQuestion {

    /** At most this many files are listed, the newest ones. */
    static final int MAX_LISTED_FILES = 10;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final String PDF_EXTENSION = ".pdf";

    /** The timesheet as read in the dialog, with its text. */
    record TimesheetFile(String fileName, byte[] content, TimesheetText text) {}

    /**
     * The text of the timesheet.
     *
     * @param text  the extracted text, {@code null} if it was not extracted or cannot be extracted
     * @param error why the text cannot be extracted, e.g. "the PDF is password-protected"; {@code null} otherwise
     */
    record TimesheetText(String text, String error) {

        /** Neither {@code mustContain} nor {@code hoursPattern} is configured, so the text is not needed. */
        static final TimesheetText NOT_EXTRACTED = new TimesheetText(null, null);

        /** Whether the text was extracted and contains anything (a scan contains no text). */
        boolean readable() {
            return text != null && !text.isBlank();
        }
    }

    /** A file of the list, with its last modification. */
    private record ListedFile(Path path, FileTime lastModified) {}

    /** A readable PDF file that was chosen, from the list or by its path. */
    private record Choice(Path path, byte[] content, boolean listed) {}

    private final Console console;
    private final DialogSupport support;
    private final DisplayFormat format;
    private final Path workingDirectory;
    private final Path homeDirectory;
    private final PdfTextExtractor textExtractor;
    private final ZoneId zone;

    /**
     * @param workingDirectory relative paths refer to this directory
     * @param homeDirectory    "~" in paths refers to this directory, and directories in it are shown with "~"
     * @param textExtractor    extracts the text of the timesheet for {@code mustContain} and {@code hoursPattern}
     * @param zone             the time zone of the times of the listed files
     */
    TimesheetQuestion(Console console, DialogSupport support, DisplayFormat format, Path workingDirectory,
                      Path homeDirectory, PdfTextExtractor textExtractor, ZoneId zone) {
        this.console = Objects.requireNonNull(console, "console must not be null");
        this.support = Objects.requireNonNull(support, "support must not be null");
        this.format = Objects.requireNonNull(format, "format must not be null");
        this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory must not be null");
        this.homeDirectory = Objects.requireNonNull(homeDirectory, "homeDirectory must not be null");
        this.textExtractor = Objects.requireNonNull(textExtractor, "textExtractor must not be null");
        this.zone = Objects.requireNonNull(zone, "zone must not be null");
    }

    /**
     * Asks for the timesheet until a readable PDF file is chosen and its warnings are confirmed.
     *
     * @param customer         the customer, with the selection of its timesheets
     * @param defaultDirectory {@code timesheetDir} of {@code settings.yaml}, {@code null} for none
     * @param period           the billing period, for the placeholders of the patterns
     */
    TimesheetFile ask(Customer customer, Path defaultDirectory, BillingPeriod period) {
        TimesheetSelection selection = customer.timesheet();
        Path directory = selection.directory() != null ? Path.of(selection.directory()) : defaultDirectory;
        while (true) {
            List<Path> listed = directory == null ? List.of() : list(directory, selection, period);
            Choice choice = listed.isEmpty() ? askPath() : askNumberOrPath(listed);
            List<String> warnings = new ArrayList<>();
            TimesheetText text = extractText(selection, choice.content());
            String fileName = choice.path().getFileName().toString();
            if (!choice.listed() && !selection.matchesFileName(fileName, period)) {
                warnings.add("The file name \"" + fileName + "\" does not match \"" + selection.fileNamePatternFor(period)
                        + "\" (timesheet.fileNamePattern of " + customer.id() + ").");
            }
            contentWarning(selection, period, text).ifPresent(warnings::add);
            if (support.confirmWarnings(warnings)) {
                return new TimesheetFile(fileName, choice.content(), text);
            }
        }
    }

    /**
     * Lists the matching PDF files of the directory, newest first; prints a note and returns an empty list if there
     * is none or the directory cannot be read.
     */
    private List<Path> list(Path directory, TimesheetSelection selection, BillingPeriod period) {
        String shown = display(directory);
        if (!Files.isDirectory(directory)) {
            console.println("ℹ The timesheet directory " + shown + " does not exist.");
            return List.of();
        }
        List<ListedFile> files;
        try (Stream<Path> entries = Files.list(directory)) {
            files = entries
                    .filter(path -> isCandidate(path, selection, period))
                    .map(this::withLastModified)
                    .flatMap(Optional::stream)
                    .sorted(Comparator.comparing(ListedFile::lastModified).reversed()
                            .thenComparing(file -> file.path().getFileName().toString()))
                    .limit(MAX_LISTED_FILES)
                    .toList();
        } catch (IOException e) {
            console.println("⚠ Cannot read the timesheet directory " + shown + " (" + reason(e) + ").");
            return List.of();
        } catch (UncheckedIOException e) { // while iterating over the directory
            console.println("⚠ Cannot read the timesheet directory " + shown + " (" + reason(e.getCause()) + ").");
            return List.of();
        }
        if (files.isEmpty()) {
            console.println("ℹ No timesheet in " + shown + (selection.hasFileNamePattern()
                    ? " matches \"" + selection.fileNamePatternFor(period) + "\"." : " (no PDF file)."));
            return List.of();
        }
        console.println("Timesheet (" + shown + ", newest first):");
        int numberWidth = String.valueOf(files.size()).length();
        int nameWidth = files.stream().mapToInt(file -> file.path().getFileName().toString().length()).max().orElse(0);
        for (int i = 0; i < files.size(); i++) {
            ListedFile file = files.get(i);
            ZonedDateTime modified = file.lastModified().toInstant().atZone(zone);
            console.println(String.format(Locale.ROOT, "  %" + numberWidth + "d  %-" + nameWidth + "s   %s %s", i + 1,
                    file.path().getFileName(), format.date(modified.toLocalDate()), TIME.format(modified)));
        }
        return files.stream().map(ListedFile::path).toList();
    }

    /** A regular PDF file (by its extension) that is not hidden and matches the file name pattern. */
    private static boolean isCandidate(Path path, TimesheetSelection selection, BillingPeriod period) {
        String name = path.getFileName().toString();
        // hidden files, e.g. the "._" files that macOS writes next to every file on some drives
        return !name.startsWith(".") && name.toLowerCase(Locale.ROOT).endsWith(PDF_EXTENSION)
                && Files.isRegularFile(path) && selection.matchesFileName(name, period);
    }

    /** The file with its last modification; empty if it cannot be read (e.g. deleted in the meantime). */
    private Optional<ListedFile> withLastModified(Path path) {
        try {
            return Optional.of(new ListedFile(path, Files.getLastModifiedTime(path)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** Enter takes the first (newest) file, a number of the list another one, anything else is a path. */
    private Choice askNumberOrPath(List<Path> listed) {
        while (true) {
            String answer = console.readPath("Number or path [1]: ").trim();
            if (answer.isEmpty()) {
                answer = "1";
            }
            Optional<Choice> choice;
            if (answer.chars().allMatch(Character::isDigit)) {
                int number = answer.length() > 3 ? 0 : Integer.parseInt(answer);
                if (number < 1 || number > listed.size()) {
                    console.println("  Please enter a number from 1 to " + listed.size() + ", or the path to the PDF"
                            + " file.");
                    continue;
                }
                choice = readPdf(listed.get(number - 1), true);
            } else {
                choice = resolve(answer).flatMap(path -> readPdf(path, false));
            }
            if (choice.isPresent()) {
                return choice.get();
            }
        }
    }

    private Choice askPath() {
        while (true) {
            String answer = console.readPath("Timesheet (PDF): ").trim();
            Optional<Choice> choice = resolve(answer).flatMap(path -> readPdf(path, false));
            if (choice.isPresent()) {
                return choice.get();
            }
        }
    }

    /** The text of the timesheet, if {@code mustContain} or {@code hoursPattern} needs it. */
    private TimesheetText extractText(TimesheetSelection selection, byte[] content) {
        if (selection.mustContain().isEmpty() && !selection.hasHoursPattern()) {
            return TimesheetText.NOT_EXTRACTED;
        }
        try {
            return new TimesheetText(textExtractor.extractText(content), null);
        } catch (InvoiceValidationException e) {
            return new TimesheetText(null, e.getMessage());
        }
    }

    /**
     * A warning if a text of {@code mustContain} is missing in the timesheet, or if its text cannot be checked; empty
     * if nothing is to be checked or everything is found.
     */
    private static Optional<String> contentWarning(TimesheetSelection selection, BillingPeriod period,
                                                   TimesheetText text) {
        if (selection.mustContain().isEmpty()) {
            return Optional.empty();
        }
        if (text.error() != null) {
            return Optional.of("The content of the timesheet cannot be checked: " + text.error() + ".");
        }
        if (!text.readable()) {
            return Optional.of("The timesheet contains no text that can be read (e.g. a scan), so its content cannot"
                    + " be checked.");
        }
        List<String> missing = selection.missingTexts(text.text(), period);
        if (missing.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of("The timesheet does not contain "
                + missing.stream().map(expected -> "\"" + expected + "\"").collect(Collectors.joining(", ")) + ".");
    }

    /** A directory in the home directory is shown with "~", e.g. "~/Downloads". */
    private String display(Path directory) {
        Path normalized = directory.toAbsolutePath().normalize();
        Path home = homeDirectory.toAbsolutePath().normalize();
        if (normalized.equals(home)) {
            return "~";
        }
        if (normalized.startsWith(home)) {
            return "~" + File.separator + home.relativize(normalized);
        }
        return normalized.toString();
    }

    /** Resolves "~" (see {@link HomePaths}) and relative paths; prints a message and returns empty if there is no such file. */
    private Optional<Path> resolve(String input) {
        if (input.isEmpty()) {
            console.println("  Please enter the path to the PDF file.");
            return Optional.empty();
        }
        String unquoted = input.length() > 1 && input.startsWith("\"") && input.endsWith("\"")
                ? input.substring(1, input.length() - 1) : input;
        Path path;
        try {
            path = HomePaths.resolve(unquoted, homeDirectory, workingDirectory);
        } catch (InvalidPathException e) {
            console.println("  Invalid path: " + input);
            return Optional.empty();
        }
        if (!Files.isRegularFile(path)) {
            console.println("  File not found: " + path);
            return Optional.empty();
        }
        return Optional.of(path.normalize());
    }

    /** Reads the file; prints a message and returns empty if it cannot be read, is empty or is not a PDF. */
    private Optional<Choice> readPdf(Path file, boolean listed) {
        byte[] content;
        try {
            content = Files.readAllBytes(file);
        } catch (IOException e) {
            console.println("  Cannot read file: " + file + " (" + reason(e) + ")");
            return Optional.empty();
        }
        if (content.length == 0) {
            console.println("  File is empty: " + file);
            return Optional.empty();
        }
        if (!Pdf.isPdf(content)) {
            console.println("  Not a PDF file: " + file);
            return Optional.empty();
        }
        return Optional.of(new Choice(file, content, listed));
    }

    /** The message of a {@link FileSystemException} also contains the path, so only its reason is used. */
    private static String reason(IOException e) {
        if (e instanceof AccessDeniedException) {
            return "access denied";
        }
        if (e instanceof FileSystemException fileSystemException) {
            return Objects.requireNonNullElse(fileSystemException.getReason(), e.getClass().getSimpleName());
        }
        return Objects.requireNonNullElse(e.getMessage(), e.getClass().getSimpleName());
    }
}
