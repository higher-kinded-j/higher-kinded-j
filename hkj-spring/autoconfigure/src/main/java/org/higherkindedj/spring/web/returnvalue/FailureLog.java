// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.OptionalInt;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;

/**
 * Writes the one log line a return-value handler leaves for a failure, at a level that matches the
 * status the failure is written with.
 *
 * <p>A failure written with a 4xx status is an expected client error, as a {@code Left} is, and
 * these handlers never log a {@code Left}. Logging it at ERROR with its stack trace would alert
 * whoever watches the error log, and bury the real server failures among them. So a 4xx is one line
 * at WARN, naming the failure's type, its message and the status, with no stack trace. Any other
 * status, a 5xx in particular, stays at ERROR with its stack trace.
 *
 * <p>The status read here is the one written on the response, not whether the failure declared one,
 * so a handler configured with a 4xx failure status, such as {@code hkj.web.try-failure-status:
 * 400}, is logged the same way.
 *
 * <p>Resolving the declared status belongs with logging it, in one place for every handler: a
 * failure that declares a status outside 100 to 999 makes {@link
 * ErrorResponseStatus#declaredBy(Object)} throw, and the handler must still leave the failure
 * itself, which is the real problem, in the log before that exception travels on.
 *
 * <p>A failure that is Spring Security refusing the caller, and that declares no status of its
 * own, is not written here at all: it is logged at WARN and handed back, so Spring Security
 * answers as it does for a plain controller method.
 */
@NullMarked
final class FailureLog {

  /** The message for the exception that reports a failure response as unwritten. */
  static final String WRITE_FAILED = "Failed to write failure response";

  private FailureLog() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Logs {@code failure}, which is written with the status it declares or {@code fallbackStatus}
   * when it declares none, and returns that status.
   *
   * <p>If the declaration cannot be read, the failure is logged at ERROR first, and the exception
   * then leaves as the one a failed write raises, so a handler reports it as it reports any other
   * failure it could not write.
   *
   * @param log the handler's logger
   * @param context what failed, such as {@code "TryPath failure in a controller method"}
   * @param failure the failure
   * @param fallbackStatus the status to write a failure with that declares none
   * @return the status the failure is written with
   * @throws RuntimeException if the failure declares a status outside 100 to 999, after logging
   *     it, or if it is Spring Security refusing the caller and declares no status of its own,
   *     after logging it at WARN
   */
  static int failed(Logger log, String context, Throwable failure, int fallbackStatus) {
    OptionalInt declared;
    try {
      declared = ErrorResponseStatus.declaredBy(failure);
    } catch (RuntimeException e) {
      log.error(context, failure);
      throw new RuntimeException(WRITE_FAILED, e);
    }
    if (declared.isEmpty() && SecurityRefusal.is(failure)) {
      warn(log, context, failure, "answered by Spring Security");
      throw (RuntimeException) failure;
    }
    int status = declared.orElse(fallbackStatus);
    if (status >= 400 && status < 500) {
      warn(log, context, failure, "HTTP " + status);
    } else {
      log.error(context, failure);
    }
    return status;
  }

  private static void warn(Logger log, String context, Throwable failure, String answer) {
    String message = failure.getMessage();
    log.warn(
        "{}: {} ({}){}",
        context,
        failure.getClass().getName(),
        answer,
        message == null ? "" : ": " + message);
  }
}
