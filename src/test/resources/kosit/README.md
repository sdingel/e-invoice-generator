# KoSIT validator configuration (test only)

`KositValidationTest` validates a generated e-invoice with the [KoSIT validator](https://github.com/itplr-kosit/validator),
the reference validator in Germany. The validator itself comes from Maven Central (`org.kosit:validator`, scope
`test`); its configuration is only available as a GitHub release and is checked in here, so that the build works
without network access. It is a test resource and not part of the delivered tool.

## Source

`xrechnung-3.0.2-validator-configuration-2026-08-31/` is the unchanged content of the release asset of the same name

- Release: [v2026-08-31](https://github.com/itplr-kosit/validator-configuration-xrechnung/releases/tag/v2026-08-31)
  of [itplr-kosit/validator-configuration-xrechnung](https://github.com/itplr-kosit/validator-configuration-xrechnung)
- File: `xrechnung-3.0.2-validator-configuration-2026-08-31.zip`
- SHA-256: `2530cd107c414511c5d0462ec10f886910395abfca820db82e83d70bf01221a8`
- Suitable validator version (from the release's changelog): 1.6.3

The test uses its scenario "EN16931 (CII)" (`urn:cen.eu:en16931:2017`): XML schema of UN/CEFACT CII D16B and the
CEN Schematron rules of EN 16931 in version 1.3.16. The XRechnung scenarios do not apply, because the tool writes
the profile EN 16931 and not XRechnung.

## Licenses

The release does not contain license files; they are taken from the source repositories:

| Part | License | File |
|---|---|---|
| Configuration (`scenarios.xml`, report XSLs, report schemas) | Apache 2.0 | [`licenses/Apache-2.0.txt`](licenses/Apache-2.0.txt), from the tag `v2026-08-31` |
| XRechnung Schematron rules (`resources/xrechnung/`) | Apache 2.0 | [`licenses/Apache-2.0.txt`](licenses/Apache-2.0.txt) (same license text in [itplr-kosit/xrechnung-schematron](https://github.com/itplr-kosit/xrechnung-schematron)) |
| CEN Schematron rules of EN 16931 (`EN16931-*-validation.xsl`) | EUPL 1.2 | [`licenses/EUPL-1.2.txt`](licenses/EUPL-1.2.txt), from the tag `validation-1.3.16` of [ConnectingEurope/eInvoicing-EN16931](https://github.com/ConnectingEurope/eInvoicing-EN16931) |
| XML schemas of UN/CEFACT CII D16B (`resources/cii/16b/xsd/`) | UN/CEFACT copyright notice | in the header of each file: may be copied unchanged |
| XML schemas of OASIS UBL 2.1 (`resources/ubl/2.1/xsd/`) | OASIS copyright notice | in the header of each file |

All files are unchanged. `.gitattributes` keeps Git from changing their line endings.

## Update

1. Download the new release asset from
   [the releases](https://github.com/itplr-kosit/validator-configuration-xrechnung/releases) and note its SHA-256.
2. Delete the old directory and unzip the new ZIP file into a directory named like the ZIP file without
   `.zip`, so that its path shows the release.
3. Change the path of `scenarios.xml` in `KositValidationTest` to the new directory.
4. Set `kosit-validator.version` in `pom.xml` to the validator version named in the release's `CHANGELOG.md`.
5. Check the licenses of the source repositories again and update `licenses/` and this file (release, file name,
   checksum, versions).
6. Run `mvn test`. If a new rule reports a finding, check whether the tool or the rule is wrong.
