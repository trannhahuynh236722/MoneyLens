# Local finance verification

Screenshots are captured by direct Android instrumentation. `production-*` directories contain the actual device data (no fixtures added). `fixture-*` directories use isolated preferences and synthetic QA names/amounts, deleted after each test. Production transactions and finance preferences are compared with SHA-256 before/after each test. APK installation uses `adb install -r`; no UTP, uninstall, or clear-data operation.

See RESULTS.md for the final checks and limitations.
