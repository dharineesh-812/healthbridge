# Planned doctor matching design

Collect a short requirement description and optional specialty, city, maximum fee, minimum experience, mode, language, and preferred date. Validate ranges, dates, string lengths, and the distinction between a mandatory filter and an optional preference. Keep requirement descriptions transient and exclude them from logs.

## Requirement analysis

Normalize text and match configurable whole terms and phrases to the specialization catalog. Joint or knee pain can suggest Orthopedics, skin rash can suggest Dermatology, hearing problems can suggest ENT, and blurred vision can suggest Ophthalmology. Support multiple candidates for ambiguous inputs and offer General Medicine when a clear specialty is unavailable. Label these results as navigation suggestions. Use a separate urgent-care notice for flagged inputs and explain that keyword checks have limited coverage.

## Ranking

Retrieve verified doctors and verified affiliations at verified, active hospitals. Apply mandatory constraints in the database. A location, consultation fee, mode, and schedule must all belong to the affiliation returned on the card. Calculate each applicable preference component from 0 to 1.

| Component | Initial configurable weight |
| --- | ---: |
| Specialization relevance | 40 |
| Location compatibility | 20 |
| Planned schedule compatibility after exceptions | 15 |
| Fee compatibility | 10 |
| Experience preference | 10 |
| Consultation mode | 5 |

Calculate the preference match score as `100 × sum(applicable weight × component) / sum(applicable weight)`. Exclude unspecified preferences from the denominator and handle an empty denominator explicitly as an unscored result. Missing provider values earn zero for an applicable preference and appear as unavailable in the explanation. Treat a required language as a filter and describe a matching optional language separately until a weight is defined. Sort by score descending and affiliation UUID ascending. Explain individual components in terms of the affiliation and show the corresponding hospital, fee, and planned availability.

For `n` eligible affiliations, computing fixed-size components costs `O(n)` time. A full in-memory sort costs `O(n log n)` time and `O(n)` space. Keep screening in PostgreSQL and load card details in batches. For large result sets, evaluate a database ranking expression or a bounded top-results heap while preserving global ordering and deterministic ties.

Planned availability can change. A score measures preference compatibility. Future refinements can improve the term catalog, localization, time-zone handling, and query efficiency using synthetic test cases.
