package com.healthbridge.discovery;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class DiscoveryService {
  record Filters(
      @Size(max = 120) String name,
      @Size(max = 120) String city,
      UUID specialty,
      UUID hospital,
      @DecimalMin("0") BigDecimal minFee,
      @DecimalMin("0") BigDecimal maxFee,
      @Min(0) Integer experience,
      @PatternMode String mode,
      @Size(max = 80) String language,
      LocalDate date) {}

  record Preferences(
      @Size(max = 120) String city,
      @DecimalMin("0.01") BigDecimal maxFee,
      @Min(1) Integer experience,
      @PatternMode String mode,
      LocalDate date,
      @Size(max = 80) String language,
      UUID specialty) {}

  record Match(
      @Size(max = 500) String requirement,
      @Valid Filters required,
      @Valid Preferences preferences) {}

  private final NamedParameterJdbcTemplate db;
  private final List<Integer> weights;

  DiscoveryService(
      NamedParameterJdbcTemplate db,
      @Value("${healthbridge.match.weights:40,20,15,10,10,5}") List<Integer> weights) {
    this.db = db;
    this.weights = List.copyOf(weights);
    if (weights.size() != 6 || weights.stream().anyMatch(w -> w < 0 || w > 1000))
      throw new IllegalArgumentException("Configure six weights between 0 and 1000");
  }

  private static final String AVAILABLE =
      """
exists(select 1 from doctor_schedules s where s.active and s.affiliation_id=v.affiliation_id and s.weekday=extract(isodow from cast(:day as date))
and not exists(select 1 from doctor_schedule_exceptions e where (e.schedule_id=s.id or e.doctor_id=v.doctor_id)
and cast(:day as date) between e.from_date and e.to_date))
""";

  record Query(String where, MapSqlParameterSource params) {}

  private Query filter(Filters f) {
    var clauses = new ArrayList<String>();
    var params = new MapSqlParameterSource();
    if (f != null) {
      if (f.minFee() != null && f.maxFee() != null && f.minFee().compareTo(f.maxFee()) > 0)
        throw ProviderManagement.invalid("Minimum fee exceeds maximum");
      add(clauses, params, "position(lower(:name) in lower(doctor_name))>0", "name", f.name());
      add(clauses, params, "lower(city)=lower(:city)", "city", f.city());
      add(
          clauses,
          params,
          "exists(select 1 from doctor_specializations ds join specializations s on"
              + " s.id=ds.specialization_id where s.active and ds.doctor_id=v.doctor_id and"
              + " s.id=:specialty)",
          "specialty",
          f.specialty());
      add(clauses, params, "hospital_id=:hospital", "hospital", f.hospital());
      add(clauses, params, "fee>=:minFee", "minFee", f.minFee());
      add(clauses, params, "fee<=:maxFee", "maxFee", f.maxFee());
      add(clauses, params, "experience_years>=:experience", "experience", f.experience());
      add(clauses, params, "(mode=:mode or mode='BOTH')", "mode", f.mode());
      add(
          clauses,
          params,
          "lower(:language)=any(regexp_split_to_array(lower(trim(languages)),' *, *'))",
          "language",
          f.language());
      add(clauses, params, AVAILABLE, "day", f.date());
    }
    return new Query(clauses.isEmpty() ? "true" : String.join(" and ", clauses), params);
  }

  private static void add(
      List<String> clauses,
      MapSqlParameterSource params,
      String clause,
      String name,
      Object value) {
    if (value != null && (!(value instanceof String s) || !s.isBlank())) {
      clauses.add(clause);
      params.addValue(name, value instanceof String text ? text.strip() : value);
    }
  }

  static void bounds(int page, int size) {
    if (page < 0 || size < 1 || size > 100)
      throw ProviderManagement.invalid("Invalid page or size (1–100)");
  }

  public List<Map<String, Object>> doctors(
      Filters f, int page, int size, String sort, UUID doctor) {
    bounds(page, size);
    var q = filter(f);
    var order =
        switch (sort) {
          case "name" -> "doctor_name";
          case "fee" -> "fee";
          case "experience" -> "experience_years desc";
          default -> throw ProviderManagement.invalid("Unknown sort");
        };
    return db.queryForList(
        "select v.*,(select d.qualifications from doctor_profiles d where d.user_id=v.doctor_id) as qualifications"
            + " from discoverable_affiliations v where "
            + q.where()
            + (doctor == null ? "" : " and v.doctor_id=:doctor")
            + " order by "
            + order
            + ", affiliation_id limit :size offset :offset",
        q.params()
            .addValue("doctor", doctor)
            .addValue("size", size)
            .addValue("offset", (long) page * size));
  }

  public List<Map<String, Object>> hospitals(
      String name, String city, UUID specialty, int page, int size, String sort, UUID id) {
    bounds(page, size);
    var c = new ArrayList<>(List.of("h.active", "h.verification_status='APPROVED'"));
    var p = new MapSqlParameterSource();
    add(c, p, "position(lower(:name) in lower(h.name))>0", "name", name);
    add(c, p, "lower(h.city)=lower(:city)", "city", city);
    add(c, p, "h.id=:id", "id", id);
    add(
        c,
        p,
        "exists(select 1 from discoverable_affiliations v join doctor_specializations ds on"
            + " ds.doctor_id=v.doctor_id join specializations s on s.id=ds.specialization_id where"
            + " v.hospital_id=h.id and s.active and s.id=:specialty)",
        "specialty",
        specialty);
    if (!List.of("name", "city").contains(sort))
      throw ProviderManagement.invalid("Unknown hospital sort");
    return db.queryForList(
        "select"
            + " h.id,h.name,h.city,h.address,h.zone,h.hospital_type,h.description,h.contact_email,h.contact_phone,h.latitude,h.longitude"
            + " from hospitals h where "
            + String.join(" and ", c)
            + " order by h."
            + sort
            + ",h.id limit :size offset :offset",
        p.addValue("size", size).addValue("offset", (long) page * size));
  }

  public List<Map<String, Object>> windows(UUID doctor) {
    return db.queryForList(
        """
select s.*,v.hospital_name,v.schedule_zone,coalesce((select string_agg(e.from_date::text || ' to ' || e.to_date::text, ', ' order by e.from_date)
from doctor_schedule_exceptions e where (e.schedule_id=s.id or e.doctor_id=v.doctor_id)
and e.to_date >= current_date),'') as leave_dates
from doctor_schedules s join discoverable_affiliations v on v.affiliation_id=s.affiliation_id
where v.doctor_id=:doctor and s.active order by s.weekday,s.start_time,s.id
""",
        Map.of("doctor", doctor));
  }

  record Ranked(Map<String, Object> provider, Double score, List<String> explanation) {}

  static class Score {
    double sum, total;
    final List<String> reasons = new ArrayList<>();

    void add(String label, double value, int weight) {
      total += weight;
      sum += weight * value;
      reasons.add(label + " (" + Math.round(value * 100) + "%, weight " + weight + ")");
    }

    Double percent() {
      return total == 0 ? null : Math.round(1000 * sum / total) / 10.0;
    }
  }

  public Map<String, Object> match(Match m, int page, int size) {
    bounds(page, size);
    var pref =
        m.preferences() == null
            ? new Preferences(null, null, null, null, null, null, null)
            : m.preferences();
    var desired = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
    String text = Objects.toString(m.requirement(), "").strip().toLowerCase(Locale.ROOT);
    if (pref.specialty() != null)
      desired.addAll(
          db.queryForList(
              "select name from specializations where id=:id and active",
              Map.of("id", pref.specialty()),
              String.class));
    else if (!text.isEmpty()) {
      for (var kw :
          db.queryForList(
              "select k.term,s.name from specialization_keywords k join specializations s on"
                  + " k.specialization_id=s.id where s.active",
              Map.of())) {
        if (Pattern.compile("(?U)(?<!\\w)" + Pattern.quote(kw.get("term").toString()) + "(?!\\w)")
            .matcher(text)
            .find()) desired.add(kw.get("name").toString());
      }
      if (desired.isEmpty()) desired.add("General Medicine");
    }
    var q = filter(m.required());
    String available = "false";
    if (pref.date() != null) {
      available = AVAILABLE.replace(":day", ":preferred");
      q.params().addValue("preferred", pref.date());
    }
    var rows =
        db.queryForList(
            "select v.*,"
                + available
                + " preferred_day from discoverable_affiliations v where "
                + q.where(),
            q.params());
    var results = new ArrayList<Ranked>();
    for (var r : rows) {
      var sc = new Score();
      if (!desired.isEmpty())
        sc.add(
            "Specialty: " + r.get("specialties"),
            Arrays.stream(r.get("specialties").toString().split(", ")).anyMatch(desired::contains)
                ? 1
                : 0,
            weights.get(0));
      if (pref.city() != null && !pref.city().isBlank())
        sc.add(
            "City: " + r.get("city"),
            pref.city().strip().equalsIgnoreCase(r.get("city").toString().strip()) ? 1 : 0,
            weights.get(1));
      if (pref.date() != null)
        sc.add(
            "Schedule on " + pref.date(),
            Boolean.TRUE.equals(r.get("preferred_day")) ? 1 : 0,
            weights.get(2));
      if (pref.maxFee() != null) {
        double fee = ((Number) r.get("fee")).doubleValue();
        sc.add(
            "Consultation fee: " + fee,
            fee == 0 ? 1 : Math.min(1, pref.maxFee().doubleValue() / fee),
            weights.get(3));
      }
      if (pref.experience() != null)
        sc.add(
            "Years of experience: " + r.get("experience_years"),
            Math.min(1, ((Number) r.get("experience_years")).doubleValue() / pref.experience()),
            weights.get(4));
      if (pref.mode() != null)
        sc.add(
            "Consultation mode: " + r.get("mode"),
            List.of(pref.mode(), "BOTH").contains(r.get("mode")) ? 1 : 0,
            weights.get(5));
      if (pref.language() != null && !pref.language().isBlank()) {
        boolean listed = Arrays.stream(r.get("languages").toString().split(","))
            .anyMatch(language -> language.strip().equalsIgnoreCase(pref.language().strip()));
        sc.reasons.add(listed ? "Preferred language is listed: " + pref.language().strip()
            : "Preferred language is unavailable in the provider's profile.");
      }
      results.add(new Ranked(r, sc.percent(), sc.reasons));
    }
    results.sort(
        Comparator.comparing(Ranked::score, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(r -> r.provider().get("affiliation_id").toString()));
    return Map.of(
        "suggestedSpecialties",
        desired,
        "total",
        results.size(),
        "results",
        results.stream().skip((long) page * size).limit(size).toList(),
        "urgentNotice",
        Pattern.compile("\\b(chest pain|unable to breathe|difficulty breathing)\\b")
            .matcher(text)
            .find());
  }
}
