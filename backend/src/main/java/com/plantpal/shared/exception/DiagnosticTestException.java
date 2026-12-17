package com.plantpal.shared.exception;

import java.time.Instant;

/**
 * Deliberately raised by the admin diagnostics route so an operator can prove that a production
 * error reaches error tracking and alerting. Rendered as HTTP 500 by {@link
 * GlobalExceptionHandler}.
 */
public class DiagnosticTestException extends PlantPalException {

  public DiagnosticTestException(String tag, Instant raisedAt) {
    super("Diagnostic test error " + tag + " at " + raisedAt, 500);
  }
}
