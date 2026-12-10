# KoSIT validator configuration (test only)

`KositValidationTest` validates a generated e-invoice with the [KoSIT validator](https://github.com/itplr-kosit/validator),
the reference validator in Germany. The validator itself comes from Maven Central (`org.kosit:validator`, scope
`test`); its configuration is only available as a GitHub release. It is a test resource and not part of the delivered
tool.

## Source

The build downloads the release asset in the phase `generate-test-resources` (`download-maven-plugin` in `pom.xml`),
checks its SHA-256 and unpacks it unchanged into `target/test-classes/kosit/configuration/`, where `KositValidator`
reads it. The plugin keeps the file in its cache in `~/.m2`, so it is downloaded only once. To run a test in the IDE
without Maven, run `mvn test-compile` once first.

The properties in `pom.xml` name the asset:

- `kosit-configuration.release`: the release (tag) of
  [itplr-kosit/validator-configuration-xrechnung](https://github.com/itplr-kosit/validator-configuration-xrechnung)
- `kosit-configuration.file`: the file name of the release asset
- `kosit-configuration.sha256`: its SHA-256
- `kosit-validator.version`: the validator version the release was built for (from the release's `CHANGELOG.md`)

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

The licenses are those of the release named in `pom.xml` (currently `v2026-08-31` with the CEN rules 1.3.16); the
license files are checked in here, because the release does not contain them.

## Update

1. Download the new release asset from
   [the releases](https://github.com/itplr-kosit/validator-configuration-xrechnung/releases) and compute its SHA-256.
2. Change `kosit-configuration.release`, `kosit-configuration.file` and `kosit-configuration.sha256` in `pom.xml`.
3. Set `kosit-validator.version` in `pom.xml` to the validator version named in the release's `CHANGELOG.md`.
4. Check the licenses of the source repositories again and update `licenses/` and this file (release, versions).
5. Run `mvn clean test` (`clean`, so that no file of the old configuration stays in `target/`). If a new rule reports
   a finding, check whether the tool or the rule is wrong.
