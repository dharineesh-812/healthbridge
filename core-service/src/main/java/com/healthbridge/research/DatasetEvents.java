
package com.healthbridge.research;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DatasetEvents {
  private final ResearchDatasetWorker worker;
  private final JdbcTemplate db;

  DatasetEvents(ResearchDatasetWorker worker,JdbcTemplate db) {
    this.worker=worker;
    this.db=db;
  }

  public boolean run(UUID id) {
    worker.process(id);
    return !Boolean.TRUE.equals(db.queryForObject("""
        SELECT EXISTS(SELECT 1 FROM research_dataset_jobs WHERE dataset_id=? AND status IN ('PENDING','RUNNING'))
        """,Boolean.class,id));
  }
}
