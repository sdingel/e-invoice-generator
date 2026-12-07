package de.steffendingel.einvoicegenerator.app;

/** How {@link InteractiveDialog} or {@link CancellationDialog} ended; {@code App} maps it to the exit code. */
public enum Outcome {
    /** The invoice or cancellation (or the dry run) was created. */
    CREATED,
    /** An error; the messages have been shown. */
    FAILED,
    /** Aborted by the user; nothing was created. */
    ABORTED
}
