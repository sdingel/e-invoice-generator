# Example timesheet

`stundennachweis-2026-10.pdf` is a fictitious timesheet for the processing chain test (`EInvoiceChainTest`).
It was created once with `TimesheetPdfs.plain(1)` (test sources, package `pdf`): a plain PDF like an Excel
export, one A4 page, embedded font, no PDF/A identification.

It is checked in instead of being created in the test because every newly created PDF contains its creation
date and a random document ID. The timesheet is embedded into the XML as Base64, so the XML could not be
compared with the expected file `expected-xml/einvoice-chain.xml`. The tool never creates timesheets; it
receives them as finished files, like this one.
