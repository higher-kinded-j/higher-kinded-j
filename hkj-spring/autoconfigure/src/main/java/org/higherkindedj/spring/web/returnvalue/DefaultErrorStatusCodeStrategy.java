// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Default {@link ErrorStatusCodeStrategy} that combines the configured {@code
 * hkj.web.error-status-mappings} property map with the built-in heuristics in {@link
 * ErrorStatusCodeMapper}.
 *
 * <p>Resolution order matches {@link ErrorStatusCodeMapper#determineStatusCode(Object, int, Map)}:
 * explicit mapping by simple class name → explicit mapping by fully-qualified class name → token
 * heuristic → {@code defaultStatus}.
 *
 * <p>A {@code Left} reaches this strategy only when it declares no status of its own and no {@link
 * ErrorStatusResolver} answers for it; see {@link ErrorStatusCodeStrategy} for the whole order.
 */
public final class DefaultErrorStatusCodeStrategy implements ErrorStatusCodeStrategy {

  private final Map<String, Integer> errorStatusMappings;

  /**
   * Creates a strategy backed by the supplied mapping table.
   *
   * @param errorStatusMappings explicit overrides keyed by simple or fully-qualified class name;
   *     {@code null} is treated as an empty map. A defensive copy is taken so subsequent mutations
   *     of the supplied map do not affect resolution.
   * @throws IllegalStateException if an entry's status is not from 100 to 999, the message naming
   *     the entry
   */
  public DefaultErrorStatusCodeStrategy(@Nullable Map<String, Integer> errorStatusMappings) {
    this.errorStatusMappings =
        errorStatusMappings == null || errorStatusMappings.isEmpty()
            ? Map.of()
            : checkedCopy(errorStatusMappings);
  }

  /**
   * Returns {@code status} when it is a three-digit status code, naming {@code source} when it is
   * not.
   *
   * <p>A configured status is checked where it is read: this class's constructor checks the mapping
   * table, and {@code HkjWebMvcAutoConfiguration} checks the properties that each hold one status.
   * The message is the one a declared status fails with, so a configured value and a declared one
   * are refused in the same words.
   *
   * @param status the configured status
   * @param source what gave the status, such as the property key
   * @return {@code status}
   * @throws IllegalStateException if {@code status} is not from 100 to 999
   */
  public static int requireStatusCode(int status, String source) {
    if (!ErrorResponseStatus.isStatusCode(status)) {
      throw new IllegalStateException(
          source + " is " + status + ", but " + ErrorResponseStatus.STATUS_RANGE);
    }
    return status;
  }

  /**
   * Copies the configured table, refusing an entry whose status is not a three-digit status code
   * and naming the property key the entry would be set by.
   */
  private static Map<String, Integer> checkedCopy(Map<String, Integer> errorStatusMappings) {
    errorStatusMappings.forEach(
        (errorType, status) ->
            requireStatusCode(status, "hkj.web.error-status-mappings." + errorType));
    return Map.copyOf(errorStatusMappings);
  }

  @Override
  public int statusCodeFor(Object error, int defaultStatus) {
    return ErrorStatusCodeMapper.determineStatusCode(error, defaultStatus, errorStatusMappings);
  }

  /**
   * Returns an unmodifiable view of the mappings backing this strategy. Useful for diagnostics and
   * tests.
   *
   * @return the configured mappings
   */
  public Map<String, Integer> mappings() {
    return errorStatusMappings;
  }
}
