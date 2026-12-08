# Example timesheet

`stundennachweis-2026-10.pdf` is a fictitious timesheet for the tests of the ZUGFeRD layer, of the business
side and of the finished JAR (e.g. `EInvoiceChainTest`, `ZugferdGoldenFileTest`, `TestData.timesheet()`,
`ExecutableJarIT`). It was created once with `TimesheetPdfs.checkedIn()` (test sources, package `zugferd`): a
plain PDF like an Excel export, one A4 page, embedded font, no PDF/A identification, with the total line
"Summe 37:30", so that the hours can be read from it (`timesheet.hoursPattern`, #127).

`stundennachweis-2026-10-without-total.pdf` is the same timesheet as it was before #127, created with
`TimesheetPdfs.plain(1)`, without the total line. It is embedded in the older golden files
(`invoice-01.pdf`, `invoice-02.pdf`, `replacement-01.pdf`), which must still read back to their models.

They are checked in instead of being created in the test because every newly created PDF contains its creation
date and a random document ID. The timesheet is embedded into the XML as Base64, so the XML of an invoice with
this attachment could not be compared with a golden file otherwise. The tool never creates timesheets; it
receives them as finished files, like these.
