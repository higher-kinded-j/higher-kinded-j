// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.actuator;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;

/**
 * Service for tracking higher-kinded-j Spring integration metrics.
 *
 * <p>Provides metrics for:
 *
 * <ul>
 *   <li>Either return value handler invocations (success/error)
 *   <li>Validated return value handler invocations (valid/invalid)
 *   <li>EitherT async return value handler invocations
 *   <li>Async operation execution times
 *   <li>Error type distributions
 *   <li>VTask virtual thread invocations (success/error) and duration
 *   <li>VStream virtual thread invocations and element counts
 * </ul>
 *
 * <p>The return value handlers record each {@code Either}, {@code EitherPath}, {@code Validated},
 * {@code ValidationPath}, {@code VTaskPath} and {@code VStreamPath} a controller returns. Recording
 * one of those by hand as well counts it twice, so call this service only for a value no handler
 * counts, such as an {@code Either} inside a {@code ResponseEntity}, or one no controller returns.
 *
 * <p>Metrics are exposed via Spring Boot Actuator and can be consumed by monitoring systems like
 * Prometheus, Grafana, etc.
 *
 * <p>Example metrics:
 *
 * <pre>
 * hkj.either.invocations{result="success"} - Count of Either Right values
 * hkj.either.invocations{result="error"} - Count of Either Left values
 * hkj.validated.invocations{result="valid"} - Count of Validated Valid values
 * hkj.validated.invocations{result="invalid"} - Count of Validated Invalid values
 * hkj.either_t.invocations{result="success"} - Count of async Either Right values
 * hkj.either_t.invocations{result="error"} - Count of async Either Left values
 * hkj.either_t.async.duration - Timer for async operation execution times
 * hkj.vtask.invocations{result="success"} - Count of successful VTask executions
 * hkj.vtask.invocations{result="error"} - Count of failed VTask executions
 * hkj.vtask.duration - Timer for VTask execution times
 * hkj.vstream.invocations{result="success"} - Count of successful VStream completions
 * hkj.vstream.invocations{result="error"} - Count of failed VStream completions
 * hkj.vstream.aborted - Count of VStream errors where the request ended, not the stream
 * hkj.vstream.elements - Distribution summary of elements emitted per stream
 * </pre>
 */
public class HkjMetricsService {

  private final MeterRegistry meterRegistry;

  // Either metrics
  private final Counter eitherSuccessCounter;
  private final Counter eitherErrorCounter;

  // Validated metrics
  private final Counter validatedValidCounter;
  private final Counter validatedInvalidCounter;

  // EitherT async metrics
  private final Counter eitherTSuccessCounter;
  private final Counter eitherTErrorCounter;
  private final Timer eitherTAsyncTimer;

  // VTask metrics
  private final Counter vtaskSuccessCounter;
  private final Counter vtaskErrorCounter;
  private final Timer vtaskDurationTimer;

  // VStream metrics
  private final Counter vstreamSuccessCounter;
  private final Counter vstreamErrorCounter;
  private final Counter vstreamAbortedCounter;

  // Effect boundary metrics
  private final Counter effectBoundarySuccessCounter;
  private final Counter effectBoundaryErrorCounter;
  private final Timer effectBoundaryDurationTimer;

  /**
   * Creates a new HkjMetricsService with the given MeterRegistry.
   *
   * @param meterRegistry the Micrometer registry for metrics
   */
  public HkjMetricsService(MeterRegistry meterRegistry) {
    this.meterRegistry = meterRegistry;

    // Initialise Either counters
    this.eitherSuccessCounter =
        Counter.builder("hkj.either.invocations")
            .description("Number of Either return value handler invocations")
            .tag("result", "success")
            .register(meterRegistry);

    this.eitherErrorCounter =
        Counter.builder("hkj.either.invocations")
            .description("Number of Either return value handler invocations")
            .tag("result", "error")
            .register(meterRegistry);

    // Initialise Validated counters
    this.validatedValidCounter =
        Counter.builder("hkj.validated.invocations")
            .description("Number of Validated return value handler invocations")
            .tag("result", "valid")
            .register(meterRegistry);

    this.validatedInvalidCounter =
        Counter.builder("hkj.validated.invocations")
            .description("Number of Validated return value handler invocations")
            .tag("result", "invalid")
            .register(meterRegistry);

    // Initialise EitherT async counters
    this.eitherTSuccessCounter =
        Counter.builder("hkj.either_t.invocations")
            .description("Number of EitherT async return value handler invocations")
            .tag("result", "success")
            .register(meterRegistry);

    this.eitherTErrorCounter =
        Counter.builder("hkj.either_t.invocations")
            .description("Number of EitherT async return value handler invocations")
            .tag("result", "error")
            .register(meterRegistry);

    // Initialise EitherT async timer
    this.eitherTAsyncTimer =
        Timer.builder("hkj.either_t.async.duration")
            .description("Duration of async EitherT operations")
            .register(meterRegistry);

    // Initialise VTask counters and timer
    this.vtaskSuccessCounter =
        Counter.builder("hkj.vtask.invocations")
            .description("Number of VTask return value handler invocations")
            .tag("result", "success")
            .register(meterRegistry);

    this.vtaskErrorCounter =
        Counter.builder("hkj.vtask.invocations")
            .description("Number of VTask return value handler invocations")
            .tag("result", "error")
            .register(meterRegistry);

    this.vtaskDurationTimer =
        Timer.builder("hkj.vtask.duration")
            .description("Duration of VTask virtual thread operations")
            .register(meterRegistry);

    // Initialise VStream counters
    this.vstreamSuccessCounter =
        Counter.builder("hkj.vstream.invocations")
            .description("Number of VStream return value handler invocations")
            .tag("result", "success")
            .register(meterRegistry);

    this.vstreamErrorCounter =
        Counter.builder("hkj.vstream.invocations")
            .description("Number of VStream return value handler invocations")
            .tag("result", "error")
            .register(meterRegistry);

    this.vstreamAbortedCounter =
        Counter.builder("hkj.vstream.aborted")
            .description(
                "Number of VStream errors where the request ended and the stream did not fail")
            .register(meterRegistry);

    // Initialise effect boundary counters and timer
    this.effectBoundarySuccessCounter =
        Counter.builder("hkj.effect.boundary.invocations")
            .description("Number of EffectBoundary invocations")
            .tag("result", "success")
            .register(meterRegistry);

    this.effectBoundaryErrorCounter =
        Counter.builder("hkj.effect.boundary.invocations")
            .description("Number of EffectBoundary invocations")
            .tag("result", "error")
            .register(meterRegistry);

    this.effectBoundaryDurationTimer =
        Timer.builder("hkj.effect.boundary.duration")
            .description("Duration of EffectBoundary program execution")
            .register(meterRegistry);
  }

  /** Records a successful Either (Right) invocation. */
  public void recordEitherSuccess() {
    eitherSuccessCounter.increment();
  }

  /**
   * Records an error Either (Left) invocation.
   *
   * @param errorType the class name of the error type
   */
  public void recordEitherError(String errorType) {
    eitherErrorCounter.increment();
    // Also track error type distribution
    Counter.builder("hkj.either.errors")
        .description("Distribution of Either error types")
        .tag("error_type", errorType)
        .register(meterRegistry)
        .increment();
  }

  /** Records a valid Validated invocation. */
  public void recordValidatedValid() {
    validatedValidCounter.increment();
  }

  /**
   * Records an invalid Validated invocation.
   *
   * @param errorCount the number of validation errors
   */
  public void recordValidatedInvalid(int errorCount) {
    validatedInvalidCounter.increment();
    // Track error count distribution
    meterRegistry.summary("hkj.validated.error_count").record(errorCount);
  }

  /** Records a successful EitherT async (Right) invocation. */
  public void recordEitherTSuccess() {
    eitherTSuccessCounter.increment();
  }

  /**
   * Records an error EitherT async (Left) invocation.
   *
   * @param errorType the class name of the error type
   */
  public void recordEitherTError(String errorType) {
    eitherTErrorCounter.increment();
    // Also track error type distribution
    Counter.builder("hkj.either_t.errors")
        .description("Distribution of EitherT error types")
        .tag("error_type", errorType)
        .register(meterRegistry)
        .increment();
  }

  /**
   * Records the duration of an async EitherT operation.
   *
   * @param durationMillis the duration in milliseconds
   */
  public void recordEitherTAsyncDuration(long durationMillis) {
    eitherTAsyncTimer.record(durationMillis, TimeUnit.MILLISECONDS);
  }

  /**
   * Records an exception that occurred during async execution.
   *
   * @param exceptionType the class name of the exception
   */
  public void recordEitherTException(String exceptionType) {
    Counter.builder("hkj.either_t.exceptions")
        .description("Exceptions during async EitherT execution")
        .tag("exception_type", exceptionType)
        .register(meterRegistry)
        .increment();
  }

  /** Records a successful VTask invocation. */
  public void recordVTaskSuccess() {
    vtaskSuccessCounter.increment();
  }

  /**
   * Records a failed VTask invocation.
   *
   * @param errorType the class name of the exception
   */
  public void recordVTaskError(String errorType) {
    vtaskErrorCounter.increment();
    Counter.builder("hkj.vtask.errors")
        .description("Distribution of VTask error types")
        .tag("error_type", errorType)
        .register(meterRegistry)
        .increment();
  }

  /**
   * Records the duration of a VTask operation.
   *
   * @param durationMillis the duration in milliseconds
   */
  public void recordVTaskDuration(long durationMillis) {
    vtaskDurationTimer.record(durationMillis, TimeUnit.MILLISECONDS);
  }

  /** Records a successful VStream completion. */
  public void recordVStreamSuccess() {
    vstreamSuccessCounter.increment();
  }

  /**
   * Records a failed VStream completion.
   *
   * @param errorType the class name of the exception, or {@code timeout} for a stream answered with
   *     a 504
   */
  public void recordVStreamError(String errorType) {
    vstreamErrorCounter.increment();
    Counter.builder("hkj.vstream.errors")
        .description("Distribution of VStream error types")
        .tag("error_type", errorType)
        .register(meterRegistry)
        .increment();
  }

  /**
   * Records a VStream cut off as its request ended, by a timeout after its response had started or
   * by its client going away or the application shutting down. It counts as an error, as {@link
   * #recordVStreamError} does, and in {@link #getVStreamAbortedCount()} as well, since the stream
   * itself did not fail.
   *
   * @param errorType what ended the request: {@code StreamAborted}, {@code ClientDisconnected} or
   *     {@code ApplicationShutdown}
   */
  public void recordVStreamAborted(String errorType) {
    // Before the error, so whoever reads the errors and then this count never takes the stream for
    // a failure
    vstreamAbortedCounter.increment();
    recordVStreamError(errorType);
  }

  /**
   * Records the number of elements emitted by a VStream.
   *
   * @param elementCount the number of elements emitted
   */
  public void recordVStreamElements(long elementCount) {
    meterRegistry.summary("hkj.vstream.elements").record(elementCount);
  }

  /** Records a successful EffectBoundary execution. */
  public void recordEffectBoundarySuccess() {
    effectBoundarySuccessCounter.increment();
  }

  /**
   * Records a failed EffectBoundary execution.
   *
   * @param errorType the class name of the exception
   */
  public void recordEffectBoundaryError(String errorType) {
    effectBoundaryErrorCounter.increment();
    Counter.builder("hkj.effect.boundary.errors")
        .description("Distribution of EffectBoundary error types")
        .tag("error_type", errorType)
        .register(meterRegistry)
        .increment();
  }

  /**
   * Records the duration of an EffectBoundary execution.
   *
   * @param durationMillis the duration in milliseconds
   */
  public void recordEffectBoundaryDuration(long durationMillis) {
    effectBoundaryDurationTimer.record(durationMillis, TimeUnit.MILLISECONDS);
  }

  /**
   * Gets the current count of EffectBoundary success invocations.
   *
   * @return the count
   */
  public double getEffectBoundarySuccessCount() {
    return effectBoundarySuccessCounter.count();
  }

  /**
   * Gets the current count of EffectBoundary error invocations.
   *
   * @return the count
   */
  public double getEffectBoundaryErrorCount() {
    return effectBoundaryErrorCounter.count();
  }

  /**
   * Gets the current count of VTask success invocations.
   *
   * @return the count
   */
  public double getVTaskSuccessCount() {
    return vtaskSuccessCounter.count();
  }

  /**
   * Gets the current count of VTask error invocations.
   *
   * @return the count
   */
  public double getVTaskErrorCount() {
    return vtaskErrorCounter.count();
  }

  /**
   * Gets the current count of VStream success invocations.
   *
   * @return the count
   */
  public double getVStreamSuccessCount() {
    return vstreamSuccessCounter.count();
  }

  /**
   * Gets the current count of VStream error invocations.
   *
   * @return the count
   */
  public double getVStreamErrorCount() {
    return vstreamErrorCounter.count();
  }

  /**
   * Gets the current count of VStream error invocations where the request ended and the stream
   * itself did not fail. {@link #getVStreamErrorCount()} includes them; read it first to subtract
   * this from it.
   *
   * @return the count
   */
  public double getVStreamAbortedCount() {
    return vstreamAbortedCounter.count();
  }

  /**
   * Gets the current count of Either success invocations.
   *
   * @return the count
   */
  public double getEitherSuccessCount() {
    return eitherSuccessCounter.count();
  }

  /**
   * Gets the current count of Either error invocations.
   *
   * @return the count
   */
  public double getEitherErrorCount() {
    return eitherErrorCounter.count();
  }

  /**
   * Gets the current count of Validated valid invocations.
   *
   * @return the count
   */
  public double getValidatedValidCount() {
    return validatedValidCounter.count();
  }

  /**
   * Gets the current count of Validated invalid invocations.
   *
   * @return the count
   */
  public double getValidatedInvalidCount() {
    return validatedInvalidCounter.count();
  }

  /**
   * Gets the current count of EitherT async success invocations.
   *
   * @return the count
   */
  public double getEitherTSuccessCount() {
    return eitherTSuccessCounter.count();
  }

  /**
   * Gets the current count of EitherT async error invocations.
   *
   * @return the count
   */
  public double getEitherTErrorCount() {
    return eitherTErrorCounter.count();
  }
}
