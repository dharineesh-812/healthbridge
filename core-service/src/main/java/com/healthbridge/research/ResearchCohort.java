
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class ResearchCohort {
  private final JdbcTemplate db;
  private final NamedParameterJdbcTemplate named;

  ResearchCohort(JdbcTemplate db,NamedParameterJdbcTemplate named) { this.db=db; this.named=named; }

  List<Candidate> eligible(Project project, Criteria criteria) {
    LocalDate baseline = project.start().atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
    return db.query("""
        SELECT p.user_id, date_part('year',age(?::date,p.date_of_birth))::int, s.region
        FROM research_synthetic_participants s JOIN patient_profiles p ON p.user_id=s.patient_id
        JOIN users u ON u.id=p.user_id AND u.status='ACTIVE' AND u.role='PATIENT'
        ORDER BY p.user_id
        """,(rs,i) -> new Candidate(rs.getObject(1,UUID.class),rs.getObject(2,Integer.class),
        rs.getString(3) == null ? null : Region.valueOf(rs.getString(3))),baseline).stream()
        .filter(candidate -> candidate.age() != null && candidate.age() >= 18
            && criteria.matches(candidate.age(),candidate.region())).toList();
  }

  List<String> values(Category category,List<Candidate> participants,Project project) {
    if (participants.isEmpty()) return List.of();
    List<UUID> ids=participants.stream().map(Candidate::id).toList();
    return switch (category) {
      case AGE_GROUP -> participants.stream().map(candidate -> ageGroup(candidate.age())).toList();
      case REGION -> participants.stream().map(candidate -> candidate.region()==null ? "Unknown" : candidate.region().name()).toList();
      case RECORD_CATEGORY -> labels(ids,"""
          SELECT DISTINCT ON (r.patient_id) r.patient_id,
            CASE WHEN c.category_code IN ('LAB_REPORT','MEDICAL_IMAGE','CONSULTATION_NOTE','PRESCRIPTION')
             THEN c.category_code ELSE 'OTHER' END FROM medical_records r
          JOIN medical_record_categories c ON c.id=r.category_id
          WHERE r.patient_id IN (:patients) AND r.record_status='ACTIVE' AND r.record_date<=:baseline
          ORDER BY r.patient_id,r.record_date DESC,r.id
          """,Map.of("patients",ids,"baseline",project.start().atZoneSameInstant(ZoneOffset.UTC).toLocalDate()));
      case CONSULTATION_QUARTER -> labels(ids,"""
          SELECT DISTINCT ON (patient_id) patient_id,to_char(starts_at AT TIME ZONE 'UTC','YYYY-"Q"Q')
          FROM appointments WHERE patient_id IN (:patients) AND status='COMPLETED' AND starts_at BETWEEN :since AND :baseline
          ORDER BY patient_id,starts_at DESC,id
          """,Map.of("patients",ids,"since",project.start().minusYears(2),"baseline",project.start()));
    };
  }

  private List<String> labels(List<UUID> ids,String sql,Map<String,?> parameters) {
    Map<UUID,String> values=named.query(sql,parameters,(row,i) -> Map.entry(row.getObject(1,UUID.class),row.getString(2)))
        .stream().collect(Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue));
    return ids.stream().map(id -> values.getOrDefault(id,"Unknown")).toList();
  }

  static String ageGroup(int age) {
    if (age < 30) return "18–29";
    if (age < 45) return "30–44";
    if (age < 60) return "45–59";
    return "60+";
  }
}
