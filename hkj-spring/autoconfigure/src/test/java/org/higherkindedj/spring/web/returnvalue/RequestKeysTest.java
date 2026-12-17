// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import java.io.IOException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("RequestKeys.answering: a step that answers the request runs once")
class RequestKeysTest {

  // Plain, so a new thread starts with nothing in it
  private final ThreadLocal<String> local = new ThreadLocal<>();
  private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

  @Test
  @DisplayName("with the request's context")
  void withTheContext() throws InterruptedException {
    try (ContextPropagation.Registration _ = registered(false, false)) {
      Runnable answering =
          capturedHolding(
              () -> RequestKeys.answering(() -> calls.add("step " + local.get()), this::fallback));

      assertThat(runOnAThreadOfItsOwn(answering)).isNull();
      assertThat(calls).containsExactly("step req-7");
    }
  }

  @Test
  @DisplayName(
      "not at all when a thread-local cannot be set: what runs in its place is given why, and"
          + " has the request's keys")
  void inPlaceWhenAThreadLocalCannotBeSet() throws InterruptedException {
    try (ContextPropagation.Registration _ = registered(true, false)) {
      Runnable answering =
          capturedHolding(
              () -> RequestKeys.answering(() -> calls.add("step " + local.get()), this::fallback));

      assertThat(runOnAThreadOfItsOwn(answering)).isNull();
      assertThat(calls).containsExactly("fallback cannot set req-7 under trace-7");
    }
  }

  @Test
  @DisplayName(
      "with the request's keys alone, in the one-argument form, when a thread-local cannot be set")
  void withTheKeysAlone() throws InterruptedException {
    try (ContextPropagation.Registration _ = registered(true, false);
        CapturedLog log = CapturedLog.of(RequestKeys.class)) {
      Runnable answering =
          capturedHolding(
              () ->
                  RequestKeys.answering(
                      () -> calls.add("step " + local.get() + " under " + traceId())));

      assertThat(runOnAThreadOfItsOwn(answering)).isNull();
      assertThat(calls).containsExactly("step null under trace-7");
      assertThat(log.events())
          .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
          .containsExactly(
              tuple(Level.WARN, "Could not give the request's context to a step that answers it"));
    }
  }

  @Test
  @DisplayName("and its own failure is thrown on as it is, a RuntimeException or an Error")
  void itsOwnFailureIsThrownOn() throws InterruptedException {
    IllegalStateException runtime = new IllegalStateException("step failed");
    AssertionError error = new AssertionError("step failed hard");
    try (ContextPropagation.Registration _ = registered(false, false)) {
      Runnable failing = capturedHolding(() -> RequestKeys.answering(failingWith(runtime)));
      Runnable failingHard = capturedHolding(() -> RequestKeys.answering(failingWith(error)));

      assertThat(runOnAThreadOfItsOwn(failing)).isSameAs(runtime);
      assertThat(runOnAThreadOfItsOwn(failingHard)).isSameAs(error);
      assertThat(calls).containsExactly("step", "step");
    }
  }

  @Test
  @DisplayName("and a failure of what runs in its place is thrown on as it is")
  void aFailureInItsPlaceIsThrownOn() throws InterruptedException {
    IllegalStateException runtime = new IllegalStateException("fallback failed");
    try (ContextPropagation.Registration _ = registered(true, false)) {
      Runnable answering =
          capturedHolding(
              () ->
                  RequestKeys.answering(
                      () -> calls.add("step"),
                      failure -> {
                        calls.add("fallback");
                        throw runtime;
                      }));

      assertThat(runOnAThreadOfItsOwn(answering)).isSameAs(runtime);
      assertThat(calls).containsExactly("fallback");
    }
  }

  @Test
  @DisplayName("and a checked exception it throws sneakily is thrown on, undeclared")
  void aSneakyCheckedFailureIsWrapped() throws InterruptedException {
    IOException checked = new IOException("step failed");
    try (ContextPropagation.Registration _ = registered(false, false)) {
      Runnable failing = capturedHolding(() -> RequestKeys.answering(failingWith(checked)));

      assertThat(runOnAThreadOfItsOwn(failing))
          .isInstanceOf(UndeclaredThrowableException.class)
          .cause()
          .isSameAs(checked);
      assertThat(calls).containsExactly("step");
    }
  }

  @Test
  @DisplayName("and a value it cannot put back once it has run is logged, not run again")
  void aFailureToPutBackIsLogged() throws InterruptedException {
    try (ContextPropagation.Registration _ = registered(false, true);
        CapturedLog log = CapturedLog.of(RequestKeys.class)) {
      Runnable answering =
          capturedHolding(
              () -> RequestKeys.answering(() -> calls.add("step " + local.get()), this::fallback));

      assertThat(runOnAThreadOfItsOwn(answering)).isNull();
      assertThat(calls).containsExactly("step req-7");
      assertThat(log.events())
          .extracting(ILoggingEvent::getLevel, ILoggingEvent::getFormattedMessage)
          .containsExactly(
              tuple(
                  Level.WARN,
                  "Could not put back the request's context after a step that answers it"));
    }
  }

  // A registration of local, whose write or clear fails when asked to
  private ContextPropagation.Registration registered(boolean writeFails, boolean clearFails) {
    return ContextPropagation.registerThreadLocal(
        local::get,
        value -> {
          if (writeFails) {
            throw new IllegalStateException("cannot set " + value);
          }
          local.set(value);
        },
        () -> {
          if (clearFails) {
            throw new IllegalStateException("cannot put back");
          }
          local.remove();
        });
  }

  // Captures the step as the request's thread would, holding req-7 with trace-7 bound
  private Runnable capturedHolding(Supplier<Runnable> capture) {
    local.set("req-7");
    try {
      return ScopedValue.where(RequestContext.TRACE_ID, "trace-7").call(capture::get);
    } finally {
      local.remove();
    }
  }

  private void fallback(Throwable failure) {
    calls.add("fallback " + failure.getMessage() + " under " + traceId());
  }

  private static String traceId() {
    return RequestContext.TRACE_ID.orElse("no trace");
  }

  private Runnable failingWith(Throwable failure) {
    return () -> {
      calls.add("step");
      RequestKeysTest.<RuntimeException>sneakyThrow(failure);
    };
  }

  @SuppressWarnings("unchecked") // T is erased, so the cast checks nothing
  private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
    throw (T) failure;
  }

  // Runs on a new virtual thread, as the starter runs a step, and gives what it threw
  private static @Nullable Throwable runOnAThreadOfItsOwn(Runnable runnable)
      throws InterruptedException {
    AtomicReference<@Nullable Throwable> thrown = new AtomicReference<>();
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                runnable.run();
              } catch (Throwable t) {
                thrown.set(t);
              }
            })
        .join();
    return thrown.get();
  }
}
