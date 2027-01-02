// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.function.Consumer;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Records the outcomes a return-value handler answers with, where there is a metrics service, and
 * keeps a failure to record away from the response.
 *
 * <p>Recording can fail because {@link HkjMetricsService} registers some of its meters when they
 * are first needed, which runs the application's own {@code MeterFilter}s.
 *
 * @param log the handler's logger
 * @param subject what the handler answers, with its article, such as {@code "a VTaskPath"}
 * @param metricsService the metrics service, or {@code null} to record nothing
 */
@NullMarked
record OutcomeRecorder(Logger log, String subject, @Nullable HkjMetricsService metricsService) {

  /**
   * Records an outcome, where there is a metrics service. A failure to record is logged and goes no
   * further: the response is owed whatever the metrics do.
   *
   * <p>Record an outcome before the write that ends its response, so that a client that has its
   * answer finds it counted. The handlers record a timeout after its 504.
   *
   * @param outcome the calls that record the outcome
   */
  void recording(Consumer<HkjMetricsService> outcome) {
    if (metricsService == null) {
      return;
    }
    try {
      outcome.accept(metricsService);
    } catch (Throwable e) {
      // An Error too: the request is still to be answered and settled
      log.error("Failed to record {}'s outcome", subject, e);
    }
  }

  /**
   * Returns the name an error is tagged with: the simple name of its class. An enum constant takes
   * its enum's name, even when the constant has a body and so a class of its own. An anonymous
   * class has no simple name, so it takes its full one, as does a class whose enclosing class is
   * missing at run time.
   *
   * <p>{@code HkjRetryMetrics} names a retried failure by the same rule, once it has unwrapped it;
   * change both together.
   *
   * @param error the error
   * @return the name to tag it with, never empty
   */
  static String errorType(Object error) {
    Class<?> type = error instanceof Enum<?> e ? e.getDeclaringClass() : error.getClass();
    try {
      // An anonymous class has no simple name
      return type.isAnonymousClass() ? type.getName() : type.getSimpleName();
    } catch (LinkageError e) {
      // Its enclosing class is missing, so only its full name can be read
      return type.getName();
    }
  }
}
