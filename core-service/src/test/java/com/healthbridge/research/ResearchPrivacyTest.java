
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ResearchPrivacyTest {
  private final ResearchPrivacyService privacy = new ResearchPrivacyService(10);

  @Test void hidesComplementaryGroupsAndGeneralizesAges() {
    Snapshot data = privacy.protect(29,Map.of(Category.AGE_GROUP,Map.of("18–29",20,"30–44",9)));
    assertEquals("20–29",data.participantBand());
    assertTrue(data.charts().getFirst().suppressed());
    assertTrue(data.charts().getFirst().cells().isEmpty());
    assertNull(privacy.band(9));
    assertEquals("18–29",ResearchCohort.ageGroup(29));
    assertEquals("30–44",ResearchCohort.ageGroup(30));
    assertEquals("60+",ResearchCohort.ageGroup(60));
  }

  @Test void rejectsUnexpectedLabelsAndSpreadsheetFormulas() {
    assertThrows(IllegalArgumentException.class,() ->
        privacy.protect(12, Map.of(Category.REGION,Map.of("person@example.test",12))));
    assertEquals("\"'  =1+1\"",ResearchPrivacyService.csvCell("  =1+1"));
    assertEquals("\"'@SUM(A1)\"",ResearchPrivacyService.csvCell("@SUM(A1)"));
  }

  @Test void blocksNearDuplicateReleasesWhenPublicValuesChange() {
    var before = Map.of(Category.AGE_GROUP,Map.of("18–29",20));
    var after = Map.of(Category.AGE_GROUP,Map.of("18–29",19));
    var earlier = privacy.protect(20,before);
    assertFalse(privacy.safeRevision(privacy.protect(19,after),earlier,1,after,before));
    var sameBand = Map.of(Category.AGE_GROUP,Map.of("18–29",21));
    assertTrue(privacy.safeRevision(privacy.protect(21,sameBand),earlier,1,sameBand,before));
  }

  @Test void rejectsInvertedCohortRanges() {
    assertFalse(new Criteria(50,25,Region.NORTH).isAgeRangeValid());
    assertTrue(new Criteria(25,50,null).isAgeRangeValid());
  }
}
