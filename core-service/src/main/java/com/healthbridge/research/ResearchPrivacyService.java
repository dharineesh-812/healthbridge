
package com.healthbridge.research;

import static com.healthbridge.research.ResearchModels.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
class ResearchPrivacyService {
  static final String DISCLOSURE = "Synthetic educational research data. Aggregate count bands only.";
  private final int minimum;

  ResearchPrivacyService(@Value("${healthbridge.research.minimum-cohort:10}") int minimum) {
    this.minimum = Math.max(10,minimum);
  }

  String band(long count) {
    if (count < minimum) return null;
    long lower = count/minimum*minimum;
    return lower + "–" + (lower+minimum-1);
  }

  Snapshot protect(int participants, Map<Category,Map<String,Integer>> counts) {
    List<Chart> charts = new ArrayList<>();
    counts.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
      Category category = entry.getKey();
      Map<String,Integer> cells = entry.getValue();
      cells.keySet().forEach(label -> validateLabel(category,label));
      boolean suppressed = cells.isEmpty() || cells.values().stream().anyMatch(n -> n < minimum);
      List<Cell> display = suppressed ? List.of() : cells.entrySet().stream().sorted(Map.Entry.comparingByKey())
          .map(cell -> new Cell(cell.getKey(),band(cell.getValue()))).toList();
      charts.add(new Chart(category,suppressed,display));
    });
    return new Snapshot(DISCLOSURE,band(participants),List.copyOf(charts));
  }

  boolean safeRevision(Snapshot current, Snapshot prior, int changedMembers,
      Map<Category,Map<String,Integer>> counts, Map<Category,Map<String,Integer>> previousCounts) {
    if (prior.equals(current)) return true;
    if (changedMembers < minimum) return false;
    for (Category scope : Category.values()) {
      Map<String,Integer> before = previousCounts.getOrDefault(scope,Map.of());
      Map<String,Integer> after = counts.getOrDefault(scope,Map.of());
      Set<String> labels = new TreeSet<>(before.keySet());
      labels.addAll(after.keySet());
      for (String label : labels) {
        int old = before.getOrDefault(label,0);
        int next = after.getOrDefault(label,0);
        if (old != next && Math.abs(old-next) < minimum) return false;
      }
    }
    return true;
  }

  byte[] csv(Snapshot snapshot) {
    StringBuilder csv = new StringBuilder("label,dimension,category,participant_count_band\r\n");
    for (Chart chart : snapshot.charts()) {
      if (chart.suppressed()) {
        csv.append(csvCell(DISCLOSURE)).append(',').append(chart.category()).append(",Suppressed,\r\n");
      }
      for (Cell cell : chart.cells()) {
        validateLabel(chart.category(),cell.label());
        csv.append(csvCell(DISCLOSURE)).append(',').append(chart.category()).append(',')
            .append(csvCell(cell.label())).append(',').append(csvCell(cell.countBand())).append("\r\n");
      }
    }
    return csv.toString().getBytes(StandardCharsets.UTF_8);
  }

  static String csvCell(String text) {
    String trimmed = text.stripLeading();
    if (!text.isEmpty() && ("\t\r\n".indexOf(text.charAt(0)) >= 0
        || !trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0)) text = "'" + text;
    return "\"" + text.replace("\"","\"\"") + "\"";
  }

  static void validateLabel(Category category,String label) {
    boolean safe = "Unknown".equals(label) || switch (category) {
      case AGE_GROUP -> Set.of("18–29","30–44","45–59","60+").contains(label);
      case REGION -> Set.of("NORTH","SOUTH","EAST","WEST","CENTRAL").contains(label);
      case RECORD_CATEGORY -> Set.of("LAB_REPORT","MEDICAL_IMAGE","CONSULTATION_NOTE","PRESCRIPTION","OTHER").contains(label);
      case CONSULTATION_QUARTER -> label.matches("20[0-9]{2}-Q[1-4]");
    };
    if (!safe) throw new IllegalArgumentException("Unsafe aggregate category");
  }
}
