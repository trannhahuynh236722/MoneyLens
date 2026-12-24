# Gate 3C QA product benchmark

Six original synthetic label fixtures exercise legibility, closely related variants and package units. No prices are printed, so the expected visible-price evidence is null. Keep the JPEG bytes frozen. The manifest records candidate hashes and ground truth. Candidate status is pending owner review.

Run the offline preflight with a new worksheet path. It checks image bounds, hashes and expected metadata, then creates a per-case worksheet for Quick Scan, Quick Scan + Memory and Hybrid. The worksheet created during Gate 3C records zero provider requests.

The future runner is the opt-in method `executeSeparatelyApprovedGate3cBenchmark` in the backend benchmark test. It requires the isolated MariaDB QA opt-in plus a separate Gate 3C execution switch and approval-file path. The approval file must come from the separate review and identify the gate, selected model, approved crop hashes, maximum requests, privacy approval, verified Free Tier, disabled Billing and the project's verified RPM, TPM and remaining RPD. The runner verifies all selected hashes before any dispatch. It accepts up to eight distinct crops and uses only Flash-Lite, a serial call path and the existing provider/credit/quota services. It creates a new results file and fails if that file already exists.

Record Quick Scan and Quick Scan + Memory baselines against the same frozen images. Evaluate each field independently, including null price, variant conflicts and exact package conversions. Join the runner's structured values, token counts, latency and errors to the worksheet by case ID and hash. Treat historical Real16 results without raw JSON as anecdotal evidence only.

Gate 3C used FAKE_QA and a loopback HTTP mock. No live approval, live provider call or billing change was made.
