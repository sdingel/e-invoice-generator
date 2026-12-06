package de.steffendingel.einvoicegenerator.business;

import de.steffendingel.einvoicegenerator.api.BillingPeriod;

import java.io.IOException;
import java.nio.file.CopyOption;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Stores the invoices in a directory: one file per invoice, no subdirectories. The file name comes from a
 * {@link FileNameTemplate}, one for invoices and one for cancellations.
 *
 * <p>Files are written to a temporary file first and then renamed, so a crash never leaves a half-written
 * invoice; an existing file is never overwritten, and an invoice number that is already used by another
 * file (recognized by either file name template, as invoices and cancellations share the numbers) is refused.
 * Loading by number and finding the files of a billing period ({@link #find}) also match both templates.
 *
 * <p>Dry runs are stored with the suffix "-dry-run" before the extension. They replace an earlier dry run
 * with the same name and are ignored when looking for earlier invoices and when loading an invoice.
 */
public final class FileInvoiceArchive implements InvoiceArchive {

    private final Path directory;
    private final FileNameTemplate fileNameTemplate;
    private final FileNameTemplate cancellationFileNameTemplate;

    /** With the default template for cancellations. */
    public FileInvoiceArchive(Path directory, String fileNameTemplate) {
        this(directory, fileNameTemplate, null);
    }

    /**
     * @param directory                    the directory of the invoices; created when the first invoice is stored
     * @param fileNameTemplate             template for the file names of invoices, or {@code null} for the default
     * @param cancellationFileNameTemplate template for the file names of cancellations, or {@code null} for the
     *                                     default
     * @throws IllegalArgumentException if the directory is a file or a template is invalid
     */
    public FileInvoiceArchive(Path directory, String fileNameTemplate, String cancellationFileNameTemplate) {
        this.directory = Objects.requireNonNull(directory, "directory must not be null").toAbsolutePath();
        if (Files.isRegularFile(this.directory)) {
            throw new IllegalArgumentException("the invoice directory is a file, not a directory: " + this.directory);
        }
        this.fileNameTemplate = new FileNameTemplate(fileNameTemplate);
        this.cancellationFileNameTemplate = new FileNameTemplate(cancellationFileNameTemplate,
                FileNameTemplate.CANCELLATION_DEFAULT, "cancellation file name template");
    }

    /** The directory of the invoices, absolute. */
    public Path directory() {
        return directory;
    }

    /** The template for the file names of invoices, with the default applied. */
    public String fileNameTemplate() {
        return fileNameTemplate.toString();
    }

    /** The template for the file names of cancellations, with the default applied. */
    public String cancellationFileNameTemplate() {
        return cancellationFileNameTemplate.toString();
    }

    private FileNameTemplate templateFor(PreparedInvoice invoice) {
        return invoice.invoice().isCancellation() ? cancellationFileNameTemplate : fileNameTemplate;
    }

    /** The files of invoices and cancellations with this number (no dry runs), sorted by name. */
    private List<Path> findNumber(String number) throws IOException {
        return Stream.concat(findFiles(fileNameTemplate.patternForNumber(number)).stream(),
                        findFiles(cancellationFileNameTemplate.patternForNumber(number)).stream())
                .distinct()
                .sorted()
                .toList();
    }

    private Path resolve(String fileName) throws IOException {
        try {
            return directory.resolve(fileName);
        } catch (InvalidPathException e) {
            // Java encodes file names with the system locale; without UTF-8 e.g. "ü" cannot be used
            throw new IOException("the file name \"" + fileName + "\" cannot be used on this system. Use a UTF-8"
                    + " locale (e.g. LANG=C.UTF-8) or a file name template without such characters", e);
        }
    }

    @Override
    public List<String> find(Customer customer, BillingPeriod period) throws IOException {
        Objects.requireNonNull(customer, "customer must not be null");
        Objects.requireNonNull(period, "period must not be null");
        return findBoth(template -> template.patternFor(customer, period));
    }

    @Override
    public List<String> find(BillingPeriod period) throws IOException {
        Objects.requireNonNull(period, "period must not be null");
        return findBoth(template -> template.patternFor(period));
    }

    @Override
    public StoredFile read(String location) throws IOException {
        Objects.requireNonNull(location, "location must not be null");
        return new StoredFile(location, Files.readAllBytes(Path.of(location)));
    }

    /** The files of invoices and cancellations (no dry runs) that match the pattern of their template. */
    private List<String> findBoth(Function<FileNameTemplate, Pattern> pattern) throws IOException {
        return Stream.concat(findFiles(pattern.apply(fileNameTemplate)).stream(),
                        findFiles(pattern.apply(cancellationFileNameTemplate)).stream())
                .distinct()
                .sorted()
                .map(Path::toString)
                .toList();
    }

    /** All invoice files (no dry runs) whose names match the pattern, sorted by name. */
    private List<Path> findFiles(Pattern pattern) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .map(Path::getFileName)
                    .map(Path::toString)
                    // A pattern with a placeholder of any value can also match a dry run file
                    .filter(name -> !FileNameTemplate.isDryRun(name))
                    .filter(name -> pattern.matcher(name).matches())
                    .sorted()
                    .map(directory::resolve)
                    .toList();
        }
    }

    @Override
    public StoredFile load(String number) throws IOException {
        Objects.requireNonNull(number, "number must not be null");
        List<Path> files = findNumber(number);
        if (files.isEmpty()) {
            throw new NoSuchInvoiceException("no invoice with number " + number + " found in " + directory + ". Only files"
                    + " whose names match the current file name templates are found: " + fileNameTemplate
                    + " (invoices), " + cancellationFileNameTemplate + " (cancellations)");
        }
        if (files.size() > 1) {
            throw new IOException("more than one invoice with number " + number + " found: " + String.join(", ",
                    files.stream().map(Path::toString).toList()));
        }
        Path file = files.get(0);
        return new StoredFile(file.toString(), Files.readAllBytes(file));
    }

    @Override
    public String store(PreparedInvoice invoice, byte[] eInvoice) throws IOException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Objects.requireNonNull(eInvoice, "eInvoice must not be null");
        Files.createDirectories(directory);
        Path target = resolve(templateFor(invoice).fileName(invoice));
        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString(), null, "invoice file already exists, not overwritten");
        }
        // Invoice numbers must be unique; a reset counter file would otherwise create a second invoice
        // with the same number under another file name (other date)
        Optional<String> sameNumber = findNumber(invoice.invoice().invoiceNumber()).stream().findFirst().map(Path::toString);
        if (sameNumber.isPresent()) {
            throw new IOException("invoice number " + invoice.invoice().invoiceNumber() + " is already used: " + sameNumber.get()
                    + ". Is the invoice counter file correct?");
        }
        // Without options, move refuses to replace an existing file (ATOMIC_MOVE would silently replace it on
        // Linux)
        return write(target, eInvoice);
    }

    @Override
    public String storeDryRun(PreparedInvoice invoice, byte[] eInvoice) throws IOException {
        Objects.requireNonNull(invoice, "invoice must not be null");
        Objects.requireNonNull(eInvoice, "eInvoice must not be null");
        Files.createDirectories(directory);
        return write(resolve(templateFor(invoice).dryRunFileName(invoice)), eInvoice, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * Writes a temporary file and moves it to the target; within the same directory this is a rename, so the
     * file appears complete at once.
     */
    private String write(Path target, byte[] eInvoice, CopyOption... options) throws IOException {
        Path temporary = Files.createTempFile(directory, ".invoice-", ".tmp");
        try {
            Files.write(temporary, eInvoice);
            Files.move(temporary, target, options);
            if (Files.size(target) != eInvoice.length) {
                throw new IOException("invoice file was not written completely: " + target);
            }
            return target.toString();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
