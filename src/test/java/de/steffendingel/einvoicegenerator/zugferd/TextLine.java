package de.steffendingel.einvoicegenerator.zugferd;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * A line of text on the first page of a PDF with its position in millimetres from the top left corner of the page,
 * for checking the layout of the template. The parts of a line (e.g. the cells of a table row) are joined with one
 * space.
 *
 * @param text     the text of the line
 * @param left     left edge of the first character
 * @param right    right edge of the last character
 * @param top      approximate top of the characters (baseline minus the height of the font)
 * @param baseline the baseline
 */
record TextLine(String text, double left, double right, double top, double baseline) {

    private static final double POINTS_PER_MM = 72 / 25.4;

    /** The lines of the first page, from top to bottom. */
    static List<TextLine> of(byte[] pdf) throws IOException {
        return of(pdf, 0, Double.MAX_VALUE);
    }

    /**
     * The lines of the first page, from top to bottom, made only of the parts that start within this horizontal range,
     * e.g. to separate blocks side by side on the same baseline.
     */
    static List<TextLine> of(byte[] pdf, double fromLeft, double toLeft) throws IOException {
        List<TextLine> parts = new ArrayList<>();
        PDFTextStripper stripper = new PDFTextStripper() {
            @Override
            protected void writeString(String text, List<TextPosition> positions) {
                TextPosition first = positions.get(0);
                TextPosition last = positions.get(positions.size() - 1);
                parts.add(new TextLine(text.strip(), first.getXDirAdj() / POINTS_PER_MM,
                        (last.getXDirAdj() + last.getWidthDirAdj()) / POINTS_PER_MM,
                        (first.getYDirAdj() - first.getHeightDir()) / POINTS_PER_MM,
                        first.getYDirAdj() / POINTS_PER_MM));
            }
        };
        stripper.setStartPage(1);
        stripper.setEndPage(1);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            stripper.getText(document);
        }
        // parts with the same baseline (to a tenth of a millimetre) form one line
        Map<Long, List<TextLine>> byBaseline = new LinkedHashMap<>();
        for (TextLine part : parts) {
            if (part.left() < fromLeft || part.left() >= toLeft) {
                continue;
            }
            byBaseline.computeIfAbsent(Math.round(part.baseline() * 10), key -> new ArrayList<>()).add(part);
        }
        return byBaseline.values().stream()
                .map(TextLine::join)
                .sorted(Comparator.comparingDouble(TextLine::baseline))
                .toList();
    }

    private static TextLine join(List<TextLine> parts) {
        List<TextLine> sorted = parts.stream().sorted(Comparator.comparingDouble(TextLine::left)).toList();
        return new TextLine(sorted.stream().map(TextLine::text).collect(Collectors.joining(" ")),
                sorted.get(0).left(), sorted.get(sorted.size() - 1).right(),
                sorted.stream().mapToDouble(TextLine::top).min().orElseThrow(), sorted.get(0).baseline());
    }

    /** The line with exactly this text. */
    static TextLine find(List<TextLine> lines, String text) {
        return lines.stream().filter(line -> line.text().equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError("no line \"" + text + "\" in " + texts(lines)));
    }

    /** The lines with exactly these texts, in this order. */
    static List<TextLine> find(List<TextLine> lines, String... texts) {
        return Arrays.stream(texts).map(text -> find(lines, text)).toList();
    }

    private static List<String> texts(List<TextLine> lines) {
        return lines.stream().map(TextLine::text).toList();
    }
}
