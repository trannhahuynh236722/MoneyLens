# SS-06 Gate 4A.3-P.3 · Owner handoff

**SHADOW_CANDIDATE_READY_WITH_LIMITATIONS.** P3 adds multi-line brand grouping, descriptor separation and brand proposals without a package size. Quick Scan can run it through an explicit, default-off debug QA parameter with an opted-in trace. V1 remains the production parser. V2 remains the comparison baseline.

| Synthetic result | V1 | V2 | P3 |
| --- | ---: | ---: | ---: |
| R brand recall | 4/19 | 14/19 | 19/19 |
| R brand precision | 4/5 | 14/16 | 19/19 |
| R multi-line brand recovery | 0/5 | 0/5 | 5/5 |
| N brand recall | 0/31 | 8/31 | 29/31 |
| N brand precision | 0/1 | 8/8 | 29/29 |
| N dedicated missing-size brand recall | 0/8 | 0/8 | 8/8 |

P3 met the locked synthetic thresholds. It assigned the correct brand role to 9/10 N multi-line groups and kept three unresolved alternatives in each spatial cohort. Its two N brand misses were abstentions. Product name, variant and package-size recall matched V2. P3 produced zero false brand attributions, descriptor-as-name errors, cross-panel merges and negative identity assignments in the measured eligible synthetic cases.

Offline JVM regression produced 106 passes and one existing hybrid assertion failure. Debug assembly and Release Kotlin compilation passed. Neither Android shadow runtime nor the existing Compose and MediaStore acceptance was executed. One earlier Gradle invocation entered the existing ADB helper task, with no forwarding reported. The final invocation excluded it.

The staged patch and index entries matched preflight. The hook writes only to optional local trace evidence, with production isolation reviewed in source. No APK launch, Cloud request, database operation, parser promotion or commit was performed.

P.4 should lock independently collected, owner-approved real spatial evidence for Quick Scan and Basket, validate the opted-in Android trace lifecycle, and resolve the hybrid assertion before any rollout decision.
