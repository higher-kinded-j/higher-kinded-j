// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.resilience;

/**
 * Exception thrown when a {@link Bulkhead} cannot accept any more concurrent or waiting callers.
 *
 * <p>The exception a bulkhead throws when it is full, or when the wait for a permit runs out,
 * records no stack trace. A bulkhead turns callers away at the rate they arrive, which is when the
 * work behind it can least afford the cost, and a trace would cost more than the call it stands
 * for. Its message names the bulkhead, where it was created with {@link Bulkhead#create(String,
 * BulkheadConfig)}. One thrown because the waiting thread was interrupted keeps its trace, as does
 * one made with the public constructor.
 *
 * @see Bulkhead
 */
public class BulkheadFullException extends RuntimeException {

  private final int maxConcurrent;
  private final int currentWaiting;

  /**
   * Creates a new BulkheadFullException.
   *
   * @param maxConcurrent the maximum concurrent executions allowed by the bulkhead
   * @param currentWaiting the current number of callers waiting for a permit
   */
  public BulkheadFullException(int maxConcurrent, int currentWaiting) {
    super("Bulkhead full: maxConcurrent=" + maxConcurrent + ", waiting=" + currentWaiting);
    this.maxConcurrent = maxConcurrent;
    this.currentWaiting = currentWaiting;
  }

  /**
   * Creates the exception a bulkhead turns a caller away with.
   *
   * @param maxConcurrent the maximum concurrent executions allowed by the bulkhead
   * @param currentWaiting the current number of callers waiting for a permit
   * @param bulkheadName the bulkhead's name, or empty for a bulkhead created without one
   * @param writableStackTrace whether to record a stack trace: only for an interrupted wait
   */
  BulkheadFullException(
      int maxConcurrent, int currentWaiting, String bulkheadName, boolean writableStackTrace) {
    super(
        "Bulkhead "
            + (bulkheadName.isEmpty() ? "" : "'" + bulkheadName + "' ")
            + "full: maxConcurrent="
            + maxConcurrent
            + ", waiting="
            + currentWaiting,
        null,
        true,
        writableStackTrace);
    this.maxConcurrent = maxConcurrent;
    this.currentWaiting = currentWaiting;
  }

  /**
   * Returns the maximum concurrent executions allowed.
   *
   * @return the maximum concurrent executions
   */
  public int maxConcurrent() {
    return maxConcurrent;
  }

  /**
   * Returns the number of callers that were waiting when this exception was thrown.
   *
   * @return the number of waiting callers
   */
  public int currentWaiting() {
    return currentWaiting;
  }
}
