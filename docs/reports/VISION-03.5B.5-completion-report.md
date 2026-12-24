# VISION-03.5B.5 Completion Report

Status **VISION_03_5B_5_STOPPED_PROVIDER_503**. The independently authorized batch used 2 of 4 Gemini requests. The durable ledger stopped at revision 6.

| Image | HTTP | Latency | Total tokens | Result |
| --- | --- | --- | --- | --- |
| RW-PER-03 | 200 | 4,261 ms | 596 | Review PASS persisted. Correct setting spray, Sea Makeup observed, category 212, safe title and null amount. |
| RW-ELEC-02 | 503 UNAVAILABLE | 6,989 ms | Unknown | Provider reported high demand. No candidate or review verdict. |
| RW-HOU-03 | Unsent | | | |
| RW-UNK-01 | Unsent | | | |

The requests started 60,101 ms apart. The first review was durably acknowledged before the second request. Two sanitized payloads were sent, with zero retries and zero real transactions. The project was moneylens-smartsnap on Free Tier with Billing OFF before dispatch and after stop. The model was gemini-3.5-flash-lite. Quota remained UNKNOWN under the owner approval.

The post-stop integrity check passed for the protected baseline, including historical ledgers, Git HEAD and index. Production remained DISABLED. The benchmark remains incomplete with two inference passes across the five images, including the historical RW-ELEC-01 result. See the execution ledger, response metrics and partial results in qa/vision-03.5B.5/.
