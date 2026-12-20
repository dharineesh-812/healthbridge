package com.healthbridge.document;

import java.nio.file.Path;

public interface DocumentSecurityScanner {
  enum Result { PASSED, DEVELOPMENT_BYPASS, UNAVAILABLE, REJECTED }
  Result scan(Path file);
}
