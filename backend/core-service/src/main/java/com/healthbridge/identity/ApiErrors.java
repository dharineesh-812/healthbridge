package com.healthbridge.identity;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
class ApiErrors extends ResponseEntityExceptionHandler {
  @ExceptionHandler(PessimisticLockingFailureException.class)
  ProblemDetail contention() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The database was busy. Retry the request.");
  }
  @ExceptionHandler(DataIntegrityViolationException.class)
  ProblemDetail conflict() {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.CONFLICT,
        "A record with these details already exists or conflicts with the requested change.");
  }

  @ExceptionHandler(JwtException.class)
  ProblemDetail invalidToken() {
    return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Invalid or expired session.");
  }
}
