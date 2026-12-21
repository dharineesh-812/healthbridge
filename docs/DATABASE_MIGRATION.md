# Database migration and rollback

1. Quiesce identity and healthcare writes. Back up PostgreSQL and the private object store and record row counts and storage object checksums. Restore both to isolated volumes for rehearsal.
2. Initialize the OAuth MySQL schema and run `infrastructure/migration/IdentityMigration.java` using the PostgreSQL and MySQL JDBC drivers on the classpath, with the source URL/user/password, destination auth URL/user/password and `HEALTHBRIDGE_MIGRATION_QUIESCED=true` supplied by private environment configuration. Run the JVM with UTC time zone.
3. Compare counts, roles, stable UUIDs and hash equality through the script. Repeat the script to establish idempotency. A conflicting UUID or unsupported source hash aborts the migration transaction.
4. Start Core on the restored PostgreSQL database, apply V13, and enable the OAuth identity outbox publisher. Verify projections and event receipts. Test previously registered credentials, new registrations, profile preservation and healthcare data access.
5. Complete split release and security verification. Obtain approval for production cutover and credential cleanup before altering the original database. Keep the original backup, unchanged source volumes and legacy credentials through the rollback window.

The local rehearsal restored 376 active accounts and 12 historical migrations. Migration copied 376 accounts and the repeat confirmed 376 identical accounts with zero inserts. The storage volume clone contained 57 files and compared byte-for-byte. V13 applied on the clone. Original production credentials, grants and persistent volumes were retained.

Before cutover, rollback consists of stopping the split preview and starting the original verified monolith with its original database and storage. Once split writers accept changes, rollback also requires reconciliation of identity and healthcare changes made after cutover. This reconciliation has not been verified.
