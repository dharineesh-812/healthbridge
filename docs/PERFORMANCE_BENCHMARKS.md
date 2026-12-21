
# Local performance benchmarks

The measurements ran on Windows with a 12th-generation Intel Core i5-12450HX (12 logical processors), 15.7 GiB host RAM, and approximately 7.6 GiB available to Docker. Spring Boot ran on the host and PostgreSQL and Redis ran in local containers. The development database contains synthetic records. Browser scenarios add synthetic fixtures as they run, so the baseline and later samples share a persistent database with some fixture growth.

Run `node e2e/performance.mjs baseline` against the Stage 6 deployment and `node e2e/performance.mjs warm` against Stage 7 from `frontend`. Each route uses 20 warm-up requests followed by 150 requests at concurrency eight, with the same filters, sorting and pagination. For fresh cache keys, set `HEALTHBRIDGE_BENCH_REQUESTS=48` and run `node e2e/performance.mjs cold`. That workload warms the JVM and connections on the common route first, then varies a sub-cent fee filter that retains positive-fee consultations. Cold results use a different sample size and SQL filter. Run the two Stage 7 workloads in separate rate-limit windows or keep combined doctor traffic within the 240-request budget. Set `HEALTHBRIDGE_BENCH_CACHE_STATS=1` on loopback to measure administrator cache counter deltas using the configured development credentials.

| Query | Phase | Mean ms | Median ms | P95 ms | P99 ms | Requests/s | Errors |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Doctor search | Stage 6 baseline | 52.93 | 48.07 | 91.62 | 105.70 | 149.5 | 0 |
| Doctor search | Stage 7 warm, concurrent build | 64.17 | 55.42 | 149.76 | 176.55 | 123.2 | 0 |
| Doctor search | Stage 7 warm, quiet | 37.20 | 33.87 | 61.26 | 76.22 | 213.29 | 0 |
| Doctor search | Stage 7 uncached keys, quiet | 24.21 | 22.86 | 33.99 | 35.17 | 310.20 | 0 |
| Hospital search | Stage 6 baseline | 29.81 | 28.44 | 43.04 | 55.58 | 265.4 | 0 |
| Hospital search | Stage 7 warm, concurrent build | 36.64 | 35.67 | 50.69 | 74.34 | 214.7 | 0 |
| Hospital search | Stage 7 warm, quiet | 32.53 | 29.39 | 65.09 | 70.18 | 237.40 | 0 |

The quiet warm run recorded 338 hits and two misses across both routes, for a 99.4% hit ratio including warm-up. The uncached run recorded 48 misses for the measured requests and 20 warm-up hits. Both reported zero cache errors. The warm path still performs one PostgreSQL catalog-generation lookup and skips the catalog projection. No per-request end-to-end SQL count was collected. On the local database a separate `EXPLAIN (ANALYZE, BUFFERS)` sample for the provider projection took 0.688 ms and touched 232 shared buffers. An empty ready-Outbox index scan took 0.057 ms and touched two shared buffers.

The quiet doctor search improved on the recorded Stage 6 sample. Hospital search slowed, and the earlier Stage 7 warm sample slowed for both endpoints while builds ran on the same machine. The cold sample had a smaller workload and ran later. The timings do not isolate the effect of Redis from JVM warm-up, fixture growth, and host contention.

## Synthetic workflow samples

Set `HEALTHBRIDGE_WORKFLOW_BENCHMARK=stage7` and run `node e2e/insurance.mjs`, `node e2e/research.mjs`, and `node e2e/operations.mjs` from `frontend`. Run `backend/mvnw.cmd -f backend/pom.xml "-Dtest=AppointmentIntegrationTest#exactlyOneOfOneHundredHttpRequestsBooksTheSlot" test` from the workspace for the isolated booking race. The timing output uses the nearest-rank percentiles, including the median column.

| Workload | Samples | Mean ms | Median ms | P95 ms | P99 ms | Requests/s | Unexpected errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Appointment race, isolated PostgreSQL and MockMvc | 100 | 3621.39 | 3607.71 | 3965.20 | 4010.46 | 24.52 | 0 |
| Simulated insurance eligibility HTTP | 3 | 959.47 | 1250.75 | 1375.68 | 1375.68 | 1.04 | 0 |
| Dataset generation submission HTTP | 2 | 82.85 | 68.62 | 97.09 | 97.09 | 12.07 | 0 |
| Proposal submission to visible administrator notification | 8 | 694.27 | 455.25 | 1577.17 | 1577.17 | 1.44 | 0 |

Booking produced one confirmation and 99 expected slot conflicts. It measures the transactional endpoint without browser, loopback HTTP or the optional broker. The browser HTTP rows measure request spans, and their throughput uses the sum of those spans. Eligibility includes a fictional provider timeout. Dataset submission timing ends at the HTTP response, while the browser still verifies subsequent generation, download and revocation. The notification sample discounts two warm-up proposals, includes proposal submission and polls visibility every 100 ms. The small workflow samples describe observed behavior. Comparable Stage 6 timings for these workloads were not captured. These local results do not establish production capacity.

The same booking scenario in the final full Maven run measured 801.17 ms mean, 858.49 ms median, 1142.55 ms P95, 1205.22 ms P99 and 78.98 requests per second, with the same outcome counts. It had earlier suite activity and a different host workload. The spread shows how sensitive the timing is to local conditions.

## Stage 8 catalog measurements

The final quiet loopback run used the same catalog scripts and machine. Warm runs measured 150 requests per route after 20 warm-up requests. The cold run measured 48 new keys after 20 warm-up requests. An eight-request pool was used throughout. The synthetic database returned 44 discoverable affiliations across 43 doctors and 44 hospitals at final verification, after one subsequent booking fixture was added.

| Query | Stage | Mean ms | P50 ms | P95 ms | P99 ms | Requests/s | Errors |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Doctor warm | 7 | 37.20 | 33.87 | 61.26 | 76.22 | 213.29 | 0 |
| Doctor warm | 8 | 34.39 | 32.91 | 60.04 | 61.97 | 228.79 | 0 |
| Hospital warm | 7 | 32.53 | 29.39 | 65.09 | 70.18 | 237.40 | 0 |
| Hospital warm | 8 | 22.16 | 17.90 | 51.80 | 60.90 | 357.73 | 0 |
| Doctor uncached keys | 7 | 24.21 | 22.86 | 33.99 | 35.17 | 310.20 | 0 |
| Doctor uncached keys | 8 | 45.02 | 35.76 | 72.28 | 89.18 | 171.98 | 0 |

The Stage 8 warm run recorded 338 hits and two misses including warm-up, a 99.4% hit ratio. The cold run measured 48 misses and 20 warm-up hits. Both reported zero cache failures. Warm samples were faster and the sampled cold path was slower. Fixture growth and workstation noise prevent attributing the differences to release changes. No end-to-end SQL count was collected. See the Stage 7 query-plan and generation-lookup notes above.

## Stage 8 workflow measurements

The Stage 8 browser samples used the same synthetic workflow scripts on the same laptop, with other verification activity running. Preloaded development fixtures changed across runs. Use the rows as observations of local workflows. The small sample sizes and workload differences limit direct comparisons with Stage 7.

| Workflow | Samples | Mean ms | P50 ms | P95 ms | P99 ms | Requests/s | Unexpected errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Appointment race, isolated PostgreSQL and MockMvc | 100 | 794.08 | 798.12 | 1141.63 | 1164.46 | 79.23 | 0 |
| Simulated insurance eligibility HTTP | 2 | 2666.04 | 2315.55 | 3016.53 | 3016.53 | 0.38 | 0 |
| Dataset submission HTTP | 2 | 664.29 | 540.79 | 787.78 | 787.78 | 1.51 | 0 |
| Proposal submission to administrator notification | 8 | 1089.75 | 1038.84 | 1488.01 | 1488.01 | 0.92 | 0 |

A Stage 8 run that overlapped builds and browser testing exhausted the 12-connection pool during the 100-patient burst. The three-second connection acquisition timeout interrupted some requests. The isolated rerun produced one booking and 99 expected conflicts. The saturation case limits any capacity claim.
