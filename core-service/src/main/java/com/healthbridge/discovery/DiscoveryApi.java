package com.healthbridge.discovery;

import static com.healthbridge.infrastructure.cache.ReferenceCache.Region.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.healthbridge.infrastructure.cache.ReferenceCache;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class DiscoveryApi {
  private final DiscoveryService search;
  private final ProviderManagement manage;
  private final JdbcTemplate db;
  private final ReferenceCache cache;
  private static final TypeReference<List<Map<String,Object>>> ROWS = new TypeReference<>() {};

  DiscoveryApi(DiscoveryService search, ProviderManagement manage, JdbcTemplate db,ReferenceCache cache) {
    this.search = search;
    this.manage = manage;
    this.db = db;
    this.cache = cache;
  }

  record Decision(@NotBlank String status) {}

  record Activation(@NotNull Boolean active) {}

  @GetMapping("/doctors")
  Object doctors(
      @Valid @ModelAttribute DiscoveryService.Filters filters,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "name") String sort) {
    if (filters.date()!=null || page>=10) return search.doctors(filters,page,size,sort,null);
    return cache.get(DOCTOR_SEARCH,List.of(filters,page,size,sort),ROWS,() -> search.doctors(filters,page,size,sort,null));
  }

  @GetMapping({"/doctors/{id:[0-9A-Fa-f-]+}", "/doctors/{id}/affiliations"})
  Object details(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
    var rows = cache.get(DOCTOR,List.of(id,page),ROWS,() -> search.doctors(null,page,100,"name",id));
    if (page == 0) ProviderManagement.changed(rows.size());
    return rows;
  }

  @GetMapping("/doctors/{id}/schedules")
  Object windows(@PathVariable UUID id) {
    return search.windows(id);
  }

  @GetMapping("/hospitals")
  Object hospitals(
      @RequestParam(required = false) @Size(max = 160) String name,
      @RequestParam(required = false) @Size(max = 120) String city,
      @RequestParam(required = false) UUID specialty,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "name") String sort) {
    if (page>=10) return search.hospitals(name,city,specialty,page,size,sort,null);
    return cache.get(HOSPITAL_SEARCH,Arrays.asList(name,city,specialty,page,size,sort),ROWS,
        () -> search.hospitals(name,city,specialty,page,size,sort,null));
  }

  @GetMapping("/hospitals/{id}")
  Object hospital(@PathVariable UUID id) {
    var rows = cache.get(HOSPITAL,id,ROWS,() -> search.hospitals(null,null,null,0,1,"name",id));
    ProviderManagement.changed(rows.size());
    return rows.get(0);
  }

  @GetMapping("/hospitals/{id}/doctors")
  Object hospitalDoctors(
      @PathVariable UUID id,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return search.doctors(
        new DiscoveryService.Filters(null, null, null, id, null, null, null, null, null, null),
        page,
        size,
        "name",
        null);
  }

  @GetMapping("/specializations")
  Object catalog() {
    return cache.get(SPECIALTIES,"active",ROWS,() -> db.queryForList("select id,name from specializations where active order by name"));
  }

  @PostMapping("/discovery/match")
  Object match(
      @Valid @RequestBody DiscoveryService.Match m,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return search.match(m, page, size);
  }

  @GetMapping("/admin/discovery/{type:hospitals|specializations|affiliations}")
  Object resources(
      @PathVariable String type,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "25") int size) {
    DiscoveryService.bounds(page, size);
    String sql =
        switch (type) {
          case "hospitals" -> "select * from hospitals order by name,id";
          case "specializations" ->
              "select s.*,coalesce((select string_agg(term,', ' order by term) from"
                  + " specialization_keywords k where k.specialization_id=s.id),'') keywords from"
                  + " specializations s order by name,id";
          default ->
              "select a.*,h.name hospital_name,d.full_name doctor_name from"
                  + " doctor_hospital_affiliations a join hospitals h on h.id=a.hospital_id join"
                  + " doctor_profiles d on d.user_id=a.doctor_id order by h.name,a.id";
        };
    return db.queryForList(sql + " limit ? offset ?", size, (long) page * size);
  }

  @PostMapping("/admin/hospitals")
  UUID addHospital(@Valid @RequestBody ProviderManagement.Hospital h) {
    return manage.hospital(null, h);
  }

  @PutMapping("/admin/hospitals/{id}")
  UUID editHospital(@PathVariable UUID id, @Valid @RequestBody ProviderManagement.Hospital h) {
    return manage.hospital(id, h);
  }

  @PatchMapping("/admin/hospitals/{id}/status")
  void activate(@PathVariable UUID id, @Valid @RequestBody Activation a) {
    ProviderManagement.changed(
        db.update("update hospitals set active=? where id=?", a.active(), id));
  }

  @PostMapping("/admin/specializations")
  UUID addSpecialty(@Valid @RequestBody ProviderManagement.Specialty s) {
    return manage.specialty(null, s);
  }

  @PutMapping("/admin/specializations/{id}")
  UUID editSpecialty(@PathVariable UUID id, @Valid @RequestBody ProviderManagement.Specialty s) {
    return manage.specialty(id, s);
  }

  @PatchMapping("/admin/{type:hospitals|affiliations}/{id}/verification")
  void review(
      Principal p,
      @PathVariable String type,
      @PathVariable UUID id,
      @Valid @RequestBody Decision d) {
    manage.review(UUID.fromString(p.getName()), type, id, d.status());
  }

  @GetMapping("/doctors/me/discovery")
  Object workspace(Principal p) {
    return manage.workspace(UUID.fromString(p.getName()));
  }

  @PutMapping("/doctors/me/professional-profile")
  void professional(Principal p, @Valid @RequestBody ProviderManagement.Professional d) {
    manage.professional(UUID.fromString(p.getName()), d);
  }

  @PostMapping("/doctors/me/affiliations")
  UUID affiliate(Principal p, @Valid @RequestBody ProviderManagement.Affiliation a) {
    return manage.affiliate(UUID.fromString(p.getName()), null, a);
  }

  @PutMapping("/doctors/me/affiliations/{id}")
  UUID updateAffiliation(
      Principal p, @PathVariable UUID id, @Valid @RequestBody ProviderManagement.Affiliation a) {
    return manage.affiliate(UUID.fromString(p.getName()), id, a);
  }

  @PostMapping("/doctors/me/schedules")
  UUID schedule(Principal p, @Valid @RequestBody ProviderManagement.Schedule s) {
    return manage.schedule(UUID.fromString(p.getName()), null, s);
  }

  @PutMapping("/doctors/me/schedules/{id}")
  UUID updateSchedule(
      Principal p, @PathVariable UUID id, @Valid @RequestBody ProviderManagement.Schedule s) {
    return manage.schedule(UUID.fromString(p.getName()), id, s);
  }

  @PostMapping("/doctors/me/schedule-exceptions")
  UUID leave(Principal p, @Valid @RequestBody ProviderManagement.Leave leave) {
    return manage.leave(UUID.fromString(p.getName()), leave);
  }

  @DeleteMapping("/doctors/me/{type:schedules|schedule-exceptions}/{id}")
  void remove(Principal p, @PathVariable String type, @PathVariable UUID id) {
    manage.remove(UUID.fromString(p.getName()), type, id);
  }
}
