# SS-06 Gate 4A.3-P.3.1 · Owner handoff

**SHADOW_QA_READY_FOR_OFFLINE_OWNER_REVIEW**

Hybrid expected 14 pending-provider fixtures by excluding unseen_highlands_235ml_clear and unseen_omo_2000g_matic. Both lack a barcode and a seeded Memory match, so the existing local routing sends all 16 unseen fixtures to the offline pending adapter. The test now verifies exact membership for both model identifiers and zero external dispatch. An isolated rerun passed.

In Debug Product Review, enable **So sánh V1 / V2 / P3** under **Semantic Shadow QA**, then choose **Quét và so sánh 3 Parser**. The button compares the actual V1, V2 and P3 on the OCR from one recognition attempt. Once the trace is verified, **Xuất Recognition Trace JSON** selects that attempt for local Downloads export. QA results are read-only. A comparison trace can appear partial in the legacy trace metadata because it does not include production Hybrid or UI mapping stages.

All three parser source hashes, locked fixture and ground-truth hashes, and the 86 archived records per parser matched. The JVM suite passed **109/109**. Debug assemble and Release Kotlin compile passed offline. The task graphs excluded the ADB helper, the Git index matched preflight, and the run made no external provider requests.

Android Compose, recognition and MediaStore export remain pending. The next gate can start with owner-approved real spatial OCR samples locked separately for Quick Scan and Basket.
