# HealthBridge demonstration

Use the [Windows quickstart](../README.md), set the documented fixture flags in the ignored `.env`, and use fictional names and private synthetic credentials. The loopback development stack supports the full write workflows. The public portfolio profile uses read-only operations. Provision administrator and research accounts privately. Configure a synthetic document scanner only on the isolated demo or use the explicitly labeled local development-only bypass.

## 60 seconds

HealthBridge connects provider discovery, booking, simulated coverage and medical record access in one workspace. A patient can find a provider, compare estimates, choose a time and control who sees a document. A researcher receives consent-scoped aggregate results. PostgreSQL guards appointments and consent while Redis and RabbitMQ support reference queries and background work.

## Three minutes

1. Search for Dr. Mira Example and open the verified synthetic provider profile.
2. Add a fictional insurer plan and review a simulated estimate. Confirm an appointment and show its status under **My appointments**.
3. Open Medical records and show a synthetic PDF, record history, and the access panel. Explain that a verified doctor needs a patient grant for the specific record.
4. Open a synthetic research invitation and show its explicit scope and the withdrawal action.

## Five minutes

Use the [system architecture](ARCHITECTURE.md) first. Explain PostgreSQL row locking and the unique partial index using the 100-request race. Show the adapter boundary and immutable booking eligibility snapshot. Follow the outbox row into RabbitMQ, including the retry and deduplication behavior. Conclude with why dataset publication and downloads revalidate consent in the database.

## Ten minutes

1. Run the three-minute scenario and show the physician consultation workspace. Request access to a synthetic record and grant it from the matching patient account. Revoke access and verify the old authorization fails.
2. Use an approved synthetic research project with enough consenting participants. Generate a dataset, open the aggregate chart, and download the permitted CSV. Withdraw a contributor's consent and show that the old release is unavailable.
3. Open **System operations** with private administrator credentials and review health, cache outcomes and outbox processing.
4. On the dedicated local development stack only, run the outage-enabled [operations checks](OBSERVABILITY.md) and show delivery after recovery. Keep the event and volume identifiers private in shared materials.
