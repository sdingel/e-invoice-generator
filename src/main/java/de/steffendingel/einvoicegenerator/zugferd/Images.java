package de.steffendingel.einvoicegenerator.zugferd;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The images a template can use, read when the layer is created, so that writing an invoice reads no files: the
 * logo and every image in the directory of an own template (not in its subdirectories). The template refers to
 * them as {@code logo} or by a path relative to its directory; the rendering gets them only from here (see
 * {@link PdfCreator}).
 *
 * <p>Images are PDF (stays a vector graphic), PNG or JPEG; SVG would need another library.
 */
final class Images {

    /** Image formats the rendering can embed. */
    static final Pattern SUPPORTED = Pattern.compile("(?i).+\\.(pdf|png|jpe?g)");

    private final String baseUri;
    private final String logoUri;
    private final Map<Path, byte[]> images;

    private Images(String baseUri, String logoUri, Map<Path, byte[]> images) {
        this.baseUri = baseUri;
        this.logoUri = logoUri;
        this.images = Map.copyOf(images);
    }

    /**
     * Reads the logo and the images in the directory of the template.
     *
     * @param template the own template, or {@code null} for the built-in one (which uses only the logo)
     * @param logo     the logo, or {@code null} for none
     * @return the images
     * @throws IOException if the logo is missing or has an unsupported format, or an image cannot be read
     */
    static Images load(Path template, Path logo) throws IOException {
        Map<Path, byte[]> images = new HashMap<>();
        String logoUri = null;
        if (logo != null) {
            Path file = logo.toAbsolutePath().normalize();
            if (!Files.isRegularFile(file)) {
                throw new IOException("logo not found: " + logo);
            }
            if (!SUPPORTED.matcher(file.getFileName().toString()).matches()) {
                throw new IOException("unsupported logo format (use PDF, PNG or JPEG): " + logo);
            }
            images.put(file, Files.readAllBytes(file));
            logoUri = file.toUri().toString();
        }
        String baseUri = null;
        if (template != null) {
            Path directory = template.toAbsolutePath().normalize().getParent();
            baseUri = directory.toUri().toString();
            for (Path file : imagesIn(directory)) {
                images.put(file, Files.readAllBytes(file));
            }
        }
        return new Images(baseUri, logoUri, images);
    }

    private static List<Path> imagesIn(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.filter(Files::isRegularFile)
                    .filter(file -> SUPPORTED.matcher(file.getFileName().toString()).matches())
                    .map(file -> file.toAbsolutePath().normalize())
                    .toList();
        }
    }

    /**
     * The directory of the own template as URI, against which relative paths in it are resolved.
     *
     * @return the URI, or {@code null} for the built-in template
     */
    String baseUri() {
        return baseUri;
    }

    /**
     * The logo for the template.
     *
     * @return its URI, or {@code null} if no logo is configured
     */
    String logoUri() {
        return logoUri;
    }

    /**
     * The content of an image.
     *
     * @param uri the resolved URI of the image, e.g. {@code file:/home/max/config/signature.png}
     * @return its content, or empty if it is not one of the images read when the layer was created
     */
    Optional<byte[]> get(String uri) {
        Objects.requireNonNull(uri, "uri must not be null");
        Path file;
        try {
            URI parsed = new URI(uri);
            if (!"file".equalsIgnoreCase(parsed.getScheme())) {
                return Optional.empty();
            }
            file = Path.of(parsed).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException | FileSystemNotFoundException e) {
            return Optional.empty();
        }
        return Optional.ofNullable(images.get(file)).map(byte[]::clone);
    }
}
