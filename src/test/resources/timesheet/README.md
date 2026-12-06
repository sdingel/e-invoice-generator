# Example timesheet

`stundennachweis-2026-10.pdf` is a fictitious timesheet for the tests of the ZUGFeRD layer and of the business
side (e.g. `EInvoiceChainTest`, `ZugferdGoldenFileTest`, `TestData.timesheet()`). It was created once with
`TimesheetPdfs.plain(1)` (test sources, package `zugferd`): a plain PDF like an Excel export, one A4 page,
embedded font, no PDF/A identification.

It is checked in instead of being created in the test because every newly created PDF contains its creation
date and a random document ID. The timesheet is embedded into the XML as Base64, so the XML of an invoice with
this attachment could not be compared with a golden file otherwise. The tool never creates timesheets; it
receives them as finished files, like this one.
