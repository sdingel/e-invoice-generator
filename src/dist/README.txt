@project.name@ @project.version@
@project.url@

Command-line tool that generates hybrid ZUGFeRD e-invoices (PDF/A-3 with embedded XML) including a
timesheet. Requires Java 17 or newer.

This directory contains:

e-invoice-generator         Start script for Linux, WSL and macOS
e-invoice-generator.cmd     Start script for Windows
lib/                        The JAR of the tool and the libraries (keep them together, next to the scripts)
examples/config/            Example configuration with fictitious data (settings.yaml, customers.yaml)
examples/templates/         The built-in invoice template (invoice.ftlh), a starting point for your own
LICENSE                     License of the tool (Apache License 2.0)
NOTICE, THIRD-PARTY.txt     Notices and licenses of the bundled libraries
licenses/                   License texts (see licenses/README.txt)

First steps:

1. On Linux/WSL/macOS make the script executable: chmod +x e-invoice-generator
2. Copy the files in examples/config/ to ~/invoices/config/ (the default configuration directory;
   another one can be given with --config <directory>) and adjust them to your data. Create the file
   invoice-counter next to them with the next invoice number, e.g. 1.
3. Start the tool: ./e-invoice-generator (Windows: e-invoice-generator.cmd). It asks for the data of
   the invoice. A test run without using up an invoice number: e-invoice-generator --dry-run

Full documentation (configuration, template, timesheet, storage):
@project.url@/blob/main/README.md
