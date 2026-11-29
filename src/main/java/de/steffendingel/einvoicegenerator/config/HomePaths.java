package de.steffendingel.einvoicegenerator.config;

import java.nio.file.Path;

/**
 * Resolves paths as the user writes them: {@code ~}, {@code ~/…} and {@code ~\…} (the Windows spelling)
 * refer to the home directory on every system, all other paths to a base directory. Used for the paths
 * in {@code settings.yaml}, the timesheet in the dialog and {@code --config}, because not every shell
 * expands "~" (e.g. cmd.exe) and YAML never does.
 */
public final class HomePaths {

    private HomePaths() {
    }

    /**
     * @param value         path as written by the user
     * @param homeDirectory directory that "~" refers to
     * @param baseDirectory directory that other relative paths refer to
     * @throws java.nio.file.InvalidPathException if the value is not a valid path
     */
    public static Path resolve(String value, Path homeDirectory, Path baseDirectory) {
        if (value.equals("~")) {
            return homeDirectory;
        }
        if (value.startsWith("~/") || value.startsWith("~\\")) {
            return homeDirectory.resolve(value.substring(2));
        }
        return baseDirectory.resolve(value);
    }
}
