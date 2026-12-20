package com.healthbridge.medicalrecord;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class MedicalErrors {
  private MedicalErrors() {}
  static ResponseStatusException denied() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"Medical record resource not found."); }
  static ResponseStatusException forbidden() { return new ResponseStatusException(HttpStatus.FORBIDDEN,"Medical records are unavailable to this account."); }
  static ResponseStatusException invalid(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
  static ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT,message); }
  static ResponseStatusException busy() { return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Medical document uploads are busy. Try again shortly."); }
  static ResponseStatusException unavailable() { return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Medical document storage is temporarily unavailable."); }
}
