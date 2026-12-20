package com.healthbridge.insurance;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class InsuranceErrors {
  private InsuranceErrors() {}

  static ResponseStatusException badRequest(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, "Insurance resource not found.");
  }

  static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }
}
