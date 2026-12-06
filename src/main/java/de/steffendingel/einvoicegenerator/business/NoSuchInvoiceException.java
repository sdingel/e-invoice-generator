package de.steffendingel.einvoicegenerator.business;

import java.io.IOException;

/** There is no stored invoice with the requested number (see {@link InvoiceArchive#load}). */
public class NoSuchInvoiceException extends IOException {

    private static final long serialVersionUID = 1L;

    public NoSuchInvoiceException(String message) {
        super(message);
    }
}
