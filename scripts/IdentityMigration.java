import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;

/** Offline administrative migration. Never used by either running business service. */
public class IdentityMigration {
  public static void main(String[] args) throws Exception {
    if (!Boolean.parseBoolean(required("HEALTHBRIDGE_MIGRATION_QUIESCED")))
      throw new IllegalStateException("Quiesce identity writers or use a restored snapshot before migration");
    try (var source=DriverManager.getConnection(required("HEALTHBRIDGE_MIGRATION_SOURCE_URL"),
            required("HEALTHBRIDGE_MIGRATION_SOURCE_USER"),required("HEALTHBRIDGE_MIGRATION_SOURCE_PASSWORD"));
         var target=DriverManager.getConnection(required("HEALTHBRIDGE_AUTH_DATABASE_URL"),
            required("HEALTHBRIDGE_AUTH_DB_USER"),required("HEALTHBRIDGE_AUTH_DB_PASSWORD"))) {
      source.setReadOnly(true);
      source.setAutoCommit(false);
      source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
      target.setAutoCommit(false);
      int inserted=0, identical=0;
      try (var original=source.prepareStatement("SELECT id,email,password_hash,role,status,created_at,updated_at FROM users ORDER BY id");
           var rows=original.executeQuery();
           var lookup=target.prepareStatement("SELECT email,password_hash,role,status,created_at,updated_at FROM users WHERE id=? FOR UPDATE");
           var insert=target.prepareStatement("INSERT INTO users(id,email,password_hash,role,status,identity_version,created_at,updated_at) VALUES (?,?,?,?,?,1,?,?)");
           var outbox=target.prepareStatement("""
               INSERT INTO identity_outbox(id,user_id,identity_version,event_type,payload) VALUES (?,?,1,'USER_REGISTERED',
                 JSON_OBJECT('schemaVersion',1,'eventId',?,'eventType','USER_REGISTERED','userId',?,
                   'email',?,'role',?,'accountStatus',?,'identityVersion',1,'occurredAt',?,'correlationId',?))
               """)) {
        while(rows.next()) {
          String id=rows.getObject("id",UUID.class).toString();
          String email=rows.getString("email"), hash=rows.getString("password_hash");
          String role=rows.getString("role"), status=rows.getString("status");
          var created=rows.getObject("created_at",OffsetDateTime.class).toInstant();
          var updated=rows.getObject("updated_at",OffsetDateTime.class).toInstant();
          if (hash==null || !hash.matches("\\$2[aby]\\$\\d{2}\\$[./A-Za-z0-9]{53}"))
            throw new IllegalStateException("Source contains an unsupported password format; migrate through an approved reset workflow");
          if (!email.equals(email.strip().toLowerCase(Locale.ROOT)) || !Set.of("ADMIN","PATIENT","DOCTOR","RESEARCHER").contains(role)
              || !Set.of("ACTIVE","DISABLED").contains(status)) throw new IllegalStateException("Source identity constraints failed");
          lookup.setString(1,id);
          try (var existing=lookup.executeQuery()) {
            if (existing.next()) {
              if (!email.equals(existing.getString(1)) || !hash.equals(existing.getString(2))
                  || !role.equals(existing.getString(3)) || !status.equals(existing.getString(4))
                  || !created.equals(existing.getTimestamp(5).toInstant()) || !updated.equals(existing.getTimestamp(6).toInstant()))
                throw new IllegalStateException("A destination UUID conflicts with the source snapshot");
              identical++;
              continue;
            }
          }
          insert.setString(1,id); insert.setString(2,email); insert.setString(3,hash);
          insert.setString(4,role); insert.setString(5,status);
          insert.setTimestamp(6,Timestamp.from(created)); insert.setTimestamp(7,Timestamp.from(updated));
          insert.executeUpdate();
          String event=UUID.nameUUIDFromBytes(("healthbridge-identity-migration:"+id).getBytes(StandardCharsets.UTF_8)).toString();
          outbox.setString(1,event); outbox.setString(2,id); outbox.setString(3,event); outbox.setString(4,id);
          outbox.setString(5,email); outbox.setString(6,role); outbox.setString(7,status);
          outbox.setString(8,updated.toString()); outbox.setString(9,event); outbox.executeUpdate();
          inserted++;
        }
        target.commit();
        source.rollback();
        System.out.printf("Identity migration verified: source=%d inserted=%d alreadyMatching=%d%n",inserted+identical,inserted,identical);
      } catch (Exception error) {
        target.rollback();
        throw new IllegalStateException("Identity migration rolled back; check destination uniqueness and source schema.");
      }
    }
  }

  private static String required(String name) {
    String value=System.getenv(name);
    if(value==null || value.isBlank()) throw new IllegalArgumentException("Missing environment setting: "+name);
    return value;
  }
}
