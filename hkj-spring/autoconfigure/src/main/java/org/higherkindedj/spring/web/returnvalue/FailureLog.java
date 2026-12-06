// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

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
 */
@NullMarked
final class FailureLog {

  private FailureLog() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Logs {@code failure}, which is being written with {@code status}.
   *
   * @param log the handler's logger
   * @param context what failed, such as {@code "TryPath failure in a controller method"}
   * @param failure the failure
   * @param status the status the response is written with
   */
  static void failed(Logger log, String context, Throwable failure, int status) {
    if (status >= 400 && status < 500) {
      String message = failure.getMessage();
      log.warn(
          "{}: {} (HTTP {}){}",
          context,
          failure.getClass().getName(),
          status,
          message == null ? "" : ": " + message);
    } else {
      log.error(context, failure);
    }
  }
}
