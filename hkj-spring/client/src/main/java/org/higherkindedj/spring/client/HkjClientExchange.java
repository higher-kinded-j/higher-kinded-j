// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runtime translators that fold an HTTP exchange into a Higher-Kinded-J Effect Path, decoding a
 * typed error from non-2xx responses.
 *
 * <p>Each translator runs a supplier that performs the HTTP call (typically a method on a Spring
 * {@code @HttpExchange} proxy returning {@link ResponseEntity}). A 2xx outcome becomes the success
 * arm of the Path; a {@link RestClientResponseException} (an HTTP error <em>response</em>) is
 * decoded via the supplied {@link ResponseErrorDecoder} into the error arm. This is the client-side
 * inverse of the server's {@code *PathReturnValueHandler}s.
 *
 * <p><b>Exception boundary.</b> Only an HTTP error response ({@code RestClientResponseException})
 * is folded into the typed error arm. Transport failures (connection refused, timeout; Spring's
 * {@code ResourceAccessException}) and decode failures ({@link ResponseErrorDecodeException}) are
 * <em>not</em> typed domain errors and so propagate, a decode failure unless the decoder has an
 * {@link ResponseErrorDecoder#onUndecodable} fallback for it. They surface synchronously from the
 * eager {@link #either}/{@link #maybe} translators and as a failed task from the deferred {@link
 * #eitherVTask}, {@link #eitherVTaskUnit} and {@link #vstream} translators, matching the
 * eager-vs-deferred nature of {@code EitherPath} vs {@code VTaskPath}/{@code VStreamPath}.
 *
 * <p><b>Interrupts.</b> In {@link #eitherVTask} and {@link #eitherVTaskUnit}, a cancelled call
 * fails the task with an {@link InterruptedException} whose cause is the client's exception, so the
 * recoveries let it through and a log keeps the client's own exception. A call is cancelled when it
 * fails with the thread's interrupt status set, as a client that closes the socket leaves it, or
 * with a failure that reports an interrupt, as a client that clears the status reports one. A
 * timeout's {@code InterruptedIOException} subclass reports no interrupt and stays an ordinary
 * failure.
 *
 * <p><b>Empty bodies.</b> A {@code Right} always holds a value, so {@link #either} and {@link
 * #eitherVTask} treat a 2xx response with no body as a fault in the exchange, like an undecodable
 * body: it propagates as an {@link EmptyResponseBodyException}, after the request has been made.
 * Declare {@code MaybePath<T>} where the body may be missing, or give the call to {@link
 * #maybeBody} first where it may also fail with a typed error, and use {@link #eitherUnit}, {@link
 * #eitherVTaskUnit} or {@link #maybeUnit} where the endpoint sends none.
 *
 * <p><b>Headers.</b> The translators above keep the body alone. {@link #eitherEntity}, {@link
 * #eitherVTaskEntity} and their {@code Unit} forms keep the response's status and headers beside
 * it.
 */
public final class HkjClientExchange {

  /**
   * Upper bound on a single SSE line and on the accumulated data of one frame, so a malicious or
   * faulty server cannot exhaust the caller's heap with one unbounded line/frame (the response body
   * is untrusted input). 1 MiB of characters is generous for a single event payload.
   */
  private static final int MAX_SSE_FRAME_CHARS = 1 << 20;

  private HkjClientExchange() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Folds a blocking HTTP call into an {@link EitherPath}: 2xx → {@code Right(body)}, 4xx/5xx →
   * {@code Left(decoded error)}. A {@code Right} always holds a value, so a 2xx response with no
   * body throws an {@link EmptyResponseBodyException}. For an endpoint that sends no body, use
   * {@link #eitherUnit}; for one whose body may be missing, {@link #maybe}, or give the call to
   * {@link #maybeBody} first.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @param <T> the success body type
   * @return an {@code EitherPath} carrying the outcome
   * @throws EmptyResponseBodyException if a 2xx response has no body
   */
  public static <E, T> EitherPath<E, T> either(
      Supplier<ResponseEntity<T>> call, ResponseErrorDecoder<E> decoder) {
    try {
      return Path.right(requireBody(call.get()));
    } catch (ExchangeRetry.Decoded ex) {
      return Path.left(ex.error());
    } catch (RestClientResponseException ex) {
      return Path.left(decoded(decoder, ex));
    }
  }

  /**
   * Folds a blocking HTTP call to an endpoint that sends no body into an {@link EitherPath}: 2xx →
   * {@code Right(Unit.INSTANCE)}, whatever the body, and 4xx/5xx → {@code Left(decoded error)}.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @return an {@code EitherPath} carrying the outcome
   */
  public static <E> EitherPath<E, Unit> eitherUnit(
      Supplier<? extends ResponseEntity<?>> call, ResponseErrorDecoder<E> decoder) {
    try {
      call.get();
      return Path.right(Unit.INSTANCE);
    } catch (ExchangeRetry.Decoded ex) {
      return Path.left(ex.error());
    } catch (RestClientResponseException ex) {
      return Path.left(decoded(decoder, ex));
    }
  }

  /**
   * Folds an HTTP call into a {@link VTaskPath} deferred on a virtual thread, yielding {@code
   * Either<E, T>}. The call is not made until the task is run, so callers can layer {@code
   * withCircuitBreaker}/{@code timeout} on the returned path. To repeat a call that is safe to
   * repeat, give the generated client to {@link HkjHttpClients#withRetry}.
   *
   * <p>A {@code Right} always holds a value, so a 2xx response with no body fails the task with an
   * {@link EmptyResponseBodyException}. For an endpoint that sends no body, use {@link
   * #eitherVTaskUnit}; for one whose body may be missing, give the call to {@link #maybeBody}
   * first.
   *
   * <p>A cancelled call, one that fails with the thread's interrupt status set or with a failure
   * that reports an interrupt, fails the task with an {@link InterruptedException} whose cause is
   * the client's exception, so the recoveries let it through. A timeout's {@code
   * InterruptedIOException} subclass stays an ordinary failure.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @param <T> the success body type
   * @return a deferred {@code VTaskPath} carrying the {@code Either} outcome
   */
  public static <E, T> VTaskPath<Either<E, T>> eitherVTask(
      Supplier<ResponseEntity<T>> call, ResponseErrorDecoder<E> decoder) {
    return Path.vtask(
        () -> {
          try {
            return Either.right(requireBody(call.get()));
          } catch (ExchangeRetry.Decoded ex) {
            return Either.left(ex.error());
          } catch (RestClientResponseException ex) {
            return Either.left(decoded(decoder, ex));
          } catch (RuntimeException ex) {
            throwIfInterrupt(ex);
            throw ex;
          }
        });
  }

  /**
   * Folds an HTTP call to an endpoint that sends no body into a {@link VTaskPath} deferred on a
   * virtual thread, yielding {@code Right(Unit.INSTANCE)} for a 2xx response, whatever the body,
   * and {@code Left(decoded error)} for 4xx/5xx. The call is not made until the task is run.
   *
   * <p>A cancelled call, one that fails with the thread's interrupt status set or with a failure
   * that reports an interrupt, fails the task with an {@link InterruptedException} whose cause is
   * the client's exception, so the recoveries let it through. A timeout's {@code
   * InterruptedIOException} subclass stays an ordinary failure.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @return a deferred {@code VTaskPath} carrying the {@code Either} outcome
   */
  public static <E> VTaskPath<Either<E, Unit>> eitherVTaskUnit(
      Supplier<? extends ResponseEntity<?>> call, ResponseErrorDecoder<E> decoder) {
    return Path.vtask(
        () -> {
          try {
            call.get();
            return Either.right(Unit.INSTANCE);
          } catch (ExchangeRetry.Decoded ex) {
            return Either.left(ex.error());
          } catch (RestClientResponseException ex) {
            return Either.left(decoded(decoder, ex));
          } catch (RuntimeException ex) {
            throwIfInterrupt(ex);
            throw ex;
          }
        });
  }

  /**
   * Folds a blocking HTTP call into an {@link EitherPath} that keeps the whole response: 2xx →
   * {@code Right(entity)}, with its status and headers, and 4xx/5xx → {@code Left(decoded error)}.
   * The entity is the value, so a 2xx response with no body is a {@code Right} too, whose {@code
   * getBody()} is {@code null}. For an endpoint that sends no body, use {@link #eitherEntityUnit}.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @param <T> the success body type
   * @return an {@code EitherPath} carrying the outcome
   */
  public static <E, T> EitherPath<E, ResponseEntity<T>> eitherEntity(
      Supplier<ResponseEntity<T>> call, ResponseErrorDecoder<E> decoder) {
    return either(() -> ResponseEntity.ok(call.get()), decoder);
  }

  /**
   * Folds a blocking HTTP call to an endpoint that sends no body into an {@link EitherPath} that
   * keeps the response's status and headers: 2xx → a {@code Right} whose body is {@code
   * Unit.INSTANCE}, whatever the body, and 4xx/5xx → {@code Left(decoded error)}.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @return an {@code EitherPath} carrying the outcome
   */
  public static <E> EitherPath<E, ResponseEntity<Unit>> eitherEntityUnit(
      Supplier<? extends ResponseEntity<?>> call, ResponseErrorDecoder<E> decoder) {
    return eitherEntity(() -> withBody(call.get(), Unit.INSTANCE), decoder);
  }

  /**
   * Folds an HTTP call into a {@link VTaskPath} deferred on a virtual thread, as {@link
   * #eitherVTask} does, keeping the whole response as {@link #eitherEntity} does.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @param <T> the success body type
   * @return a deferred {@code VTaskPath} carrying the {@code Either} outcome
   */
  public static <E, T> VTaskPath<Either<E, ResponseEntity<T>>> eitherVTaskEntity(
      Supplier<ResponseEntity<T>> call, ResponseErrorDecoder<E> decoder) {
    return eitherVTask(() -> ResponseEntity.ok(call.get()), decoder);
  }

  /**
   * Folds an HTTP call to an endpoint that sends no body into a {@link VTaskPath} deferred on a
   * virtual thread, keeping the response's status and headers as {@link #eitherEntityUnit} does.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param decoder decodes a failed response into a typed error
   * @param <E> the typed error
   * @return a deferred {@code VTaskPath} carrying the {@code Either} outcome
   */
  public static <E> VTaskPath<Either<E, ResponseEntity<Unit>>> eitherVTaskEntityUnit(
      Supplier<? extends ResponseEntity<?>> call, ResponseErrorDecoder<E> decoder) {
    return eitherVTaskEntity(() -> withBody(call.get(), Unit.INSTANCE), decoder);
  }

  /**
   * Folds a blocking HTTP call into a {@link MaybePath}: 2xx with a body → {@code Just(body)}, a
   * 404 or an empty 2xx body → {@code Nothing}. Other failures propagate as the original exception.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param <T> the success body type
   * @return a {@code MaybePath} carrying the outcome
   */
  public static <T> MaybePath<T> maybe(Supplier<ResponseEntity<T>> call) {
    try {
      // Path.maybe folds null (an empty 2xx body) to Nothing and a present body to Just.
      return Path.maybe(call.get().getBody());
    } catch (RestClientResponseException ex) {
      if (isNotFound(ex)) {
        return Path.nothing();
      }
      throw ex;
    }
  }

  /**
   * Folds a blocking HTTP call to an endpoint that sends no body into a {@link MaybePath}: 2xx →
   * {@code Just(Unit.INSTANCE)}, whatever the body, and 404 → {@code Nothing}. Other failures
   * propagate as the original exception.
   *
   * @param call performs the HTTP call and returns the response entity
   * @return a {@code MaybePath} carrying the outcome
   */
  public static MaybePath<Unit> maybeUnit(Supplier<? extends ResponseEntity<?>> call) {
    try {
      call.get();
      return Path.just(Unit.INSTANCE);
    } catch (RestClientResponseException ex) {
      if (isNotFound(ex)) {
        return Path.nothing();
      }
      throw ex;
    }
  }

  /**
   * Reads the body of an HTTP call as a {@link Maybe}, for a lookup that can also fail with a typed
   * error: 2xx with a body → {@code Just(body)}, and an empty 2xx body → {@code Nothing}. An error
   * response propagates as it is. Give the call this returns to {@link #either} or {@link
   * #eitherVTask}, by way of {@link #nothingOn404} where a 404 finds nothing too.
   *
   * @param call performs the HTTP call and returns the response entity
   * @param <T> the success body type
   * @return a call whose response holds the {@code Maybe}
   */
  public static <T> Supplier<ResponseEntity<Maybe<T>>> maybeBody(Supplier<ResponseEntity<T>> call) {
    return () -> {
      ResponseEntity<T> response = call.get();
      return withBody(response, Maybe.fromNullable(response.getBody()));
    };
  }

  /**
   * Reads the outcome of an HTTP call to an endpoint that sends no body as a {@link Maybe}, as
   * {@link #maybeBody} does for one that sends a body: 2xx → {@code Just(Unit.INSTANCE)}, whatever
   * the body.
   *
   * @param call performs the HTTP call and returns the response entity
   * @return a call whose response holds the {@code Maybe}
   */
  public static Supplier<ResponseEntity<Maybe<Unit>>> maybeUnitBody(
      Supplier<? extends ResponseEntity<?>> call) {
    return () -> withBody(call.get(), Maybe.just(Unit.INSTANCE));
  }

  /**
   * Reads a 404 as finding nothing, for a call that {@link #maybeBody} or {@link #maybeUnitBody}
   * gave: 404 → {@code Nothing}, whatever the body, which is not decoded. Any other error response
   * propagates as it is.
   *
   * @param call performs the HTTP call and returns the response that holds the {@code Maybe}
   * @param <T> the success body type
   * @return a call whose response holds {@code Nothing} where the server answers 404
   */
  public static <T> Supplier<ResponseEntity<Maybe<T>>> nothingOn404(
      Supplier<ResponseEntity<Maybe<T>>> call) {
    return () -> {
      try {
        return call.get();
      } catch (RestClientResponseException ex) {
        if (isNotFound(ex)) {
          return new ResponseEntity<>(Maybe.nothing(), ex.getStatusCode());
        }
        throw ex;
      }
    };
  }

  /**
   * Folds a Server-Sent-Event response into a {@link VStreamPath}: each {@code data:} frame is
   * decoded into {@code T}, an {@code event: complete} frame ends the stream, and an {@code event:
   * error} frame fails it with an {@link SseStreamException}. This is the client-side inverse of
   * the server's {@code VStreamPathReturnValueHandler} SSE format.
   *
   * <p>Consumption is lazy: the supplier is invoked, and frames are read and decoded one at a time
   * as the path is pulled. The stream is closed once the path is drained to completion, fails, or
   * is stopped early by {@code take(n)} or by a terminal such as {@code headOption()} or {@code
   * find(...)} (bracket semantics over {@link VStream#unfold}).
   *
   * @param source supplies the SSE response body stream
   * @param elementType the element type each {@code data:} frame decodes into
   * @param mapper the Jackson 3.x mapper used to decode each frame
   * @param <T> the element type
   * @return a {@code VStreamPath} over the decoded elements
   */
  public static <T> VStreamPath<T> vstream(
      Supplier<InputStream> source, Class<T> elementType, JsonMapper mapper) {
    Objects.requireNonNull(source, "source");
    Objects.requireNonNull(elementType, "elementType");
    Objects.requireNonNull(mapper, "mapper");
    // Acquire, use and release the same BufferedReader: closing the outermost wrapper releases the
    // whole chain down to the underlying stream, and acquire/release stay symmetric.
    return Path.vstreamBracket(
        VTask.of(
            () ->
                new BufferedReader(
                    new InputStreamReader(
                        Objects.requireNonNull(source.get(), "SSE source stream must not be null"),
                        StandardCharsets.UTF_8))),
        reader -> VStream.unfold(reader, r -> VTask.of(() -> readSseFrame(r, elementType, mapper))),
        reader ->
            VTask.of(
                () -> {
                  reader.close();
                  return Unit.INSTANCE;
                }));
  }

  /**
   * Reads and decodes the next SSE {@code data:} frame from {@code reader}, returning the decoded
   * element paired with the (same, advanced) reader as the next unfold state, or empty when the
   * stream completes ({@code event: complete} or end-of-input). An {@code event: error} frame
   * throws {@link SseStreamException}. Because this runs inside a pulled {@code VTask}, any failure
   * (parse, I/O, or error frame) surfaces as a failed step that the surrounding bracket releases.
   */
  static <T> Optional<VStream.Seed<T, BufferedReader>> readSseFrame(
      BufferedReader reader, Class<T> elementType, JsonMapper mapper) throws IOException {
    String event = null;
    StringBuilder data = new StringBuilder();
    String line;
    while ((line = readBoundedLine(reader)) != null) {
      if (line.isEmpty()) {
        // Blank line ends a frame. A `complete` event ends the stream; otherwise emit any
        // accumulated data, or (a keepalive/comment frame with none) reset and read the next frame.
        if ("complete".equals(event)) {
          return Optional.empty();
        }
        Optional<VStream.Seed<T, BufferedReader>> frame =
            emitDataFrame(event, data, reader, elementType, mapper);
        if (frame.isPresent()) {
          return frame;
        }
        event = null;
        data.setLength(0);
      } else if (line.startsWith("event:")) {
        // SSE drops one space after the colon; any other white space belongs to the name.
        String name = line.substring("event:".length());
        event = name.startsWith(" ") ? name.substring(1) : name;
      } else if (line.startsWith("data:")) {
        if (!data.isEmpty()) {
          data.append('\n');
        }
        data.append(line.substring("data:".length()).trim());
        if (data.length() > MAX_SSE_FRAME_CHARS) {
          throw new SseStreamException("SSE frame exceeded " + MAX_SSE_FRAME_CHARS + " characters");
        }
      }
      // other SSE fields (id:, retry:) and comment lines (":") are ignored
    }
    // End-of-input: fail a pending error, emit a final unterminated frame, else complete.
    return emitDataFrame(event, data, reader, elementType, mapper);
  }

  /**
   * Resolves a completed SSE frame, shared by the blank-line frame boundary and end-of-input so the
   * terminal decision lives in one place: an {@code error} event fails with {@link
   * SseStreamException}, as does a frame whose data is JSON {@code null}; a non-{@code complete}
   * frame carrying data decodes into a {@link VStream.Seed}; anything else (a {@code complete}
   * frame, or a frame with no data) yields empty. The caller decides what empty means — continue
   * reading mid-stream, or finish at end-of-input.
   */
  private static <T> Optional<VStream.Seed<T, BufferedReader>> emitDataFrame(
      @Nullable String event,
      StringBuilder data,
      BufferedReader reader,
      Class<T> elementType,
      JsonMapper mapper) {
    String payload = data.toString().trim();
    if ("error".equals(event)) {
      throw new SseStreamException(payload);
    }
    if (!"complete".equals(event) && !data.isEmpty()) {
      @Nullable T element = mapper.readValue(payload, elementType);
      // A stream holds no null element, so a frame whose data is JSON null is a bad frame
      if (element == null) {
        throw new SseStreamException("SSE frame data is null, and a stream holds no null element");
      }
      return Optional.of(new VStream.Seed<>(element, reader));
    }
    return Optional.empty();
  }

  /**
   * Reads one line, normalising CRLF, but aborts with {@link SseStreamException} once a single line
   * exceeds {@link #MAX_SSE_FRAME_CHARS} — unlike {@link BufferedReader#readLine()}, which would
   * buffer an unbounded line from an untrusted stream. Returns {@code null} at end-of-input.
   */
  private static @Nullable String readBoundedLine(BufferedReader reader) throws IOException {
    int c = reader.read();
    if (c == -1) {
      return null;
    }
    StringBuilder line = new StringBuilder();
    // SSE lines are terminated by LF, CR, or CRLF (W3C). Stop on either terminator.
    while (c != -1 && c != '\n' && c != '\r') {
      if (line.length() >= MAX_SSE_FRAME_CHARS) {
        throw new SseStreamException("SSE line exceeded " + MAX_SSE_FRAME_CHARS + " characters");
      }
      line.append((char) c);
      c = reader.read();
    }
    if (c == '\r') {
      // Consume a following LF if this is a CRLF pair; otherwise leave it for the next read.
      reader.mark(1);
      if (reader.read() != '\n') {
        reader.reset();
      }
    }
    return line.toString();
  }

  /**
   * Throws an {@link InterruptedException} whose cause is {@code failure} when the call was
   * cancelled, and returns otherwise. A recovery lets the interrupt through, and a log keeps the
   * client's own exception.
   *
   * <p>The call was cancelled when the thread's interrupt status is set, as the JDK leaves it when
   * it closes a virtual thread's socket, and HttpClient 5 when it cancels a request. It was also
   * cancelled when the failure reports an interrupt, by {@link Causes#reportsInterrupt(Throwable)},
   * as a client that clears the status reports one. A timeout's {@code InterruptedIOException}
   * subclass reports no interrupt.
   */
  private static void throwIfInterrupt(RuntimeException failure) throws InterruptedException {
    // This runs on the thread that made the call, so the status is the caller's own
    if (!Thread.currentThread().isInterrupted() && !Causes.reportsInterrupt(failure)) {
      return;
    }
    InterruptedException interrupt =
        new InterruptedException("The HTTP call reported an interrupt");
    interrupt.initCause(failure);
    throw interrupt;
  }

  /**
   * Returns a 2xx response's body, throwing {@link EmptyResponseBodyException} when there is none,
   * since a {@code Right} needs a value.
   */
  private static <T> T requireBody(ResponseEntity<T> response) {
    T body = response.getBody();
    if (body == null) {
      throw new EmptyResponseBodyException(response.getStatusCode(), response.getHeaders());
    }
    return body;
  }

  /** Decodes a failed response, enforcing the {@link ResponseErrorDecoder} non-null contract. */
  static <E> E decoded(ResponseErrorDecoder<E> decoder, RestClientResponseException ex) {
    return Objects.requireNonNull(
        decoder.decode(toErrorResponse(ex)), "ResponseErrorDecoder returned null");
  }

  private static <T> ResponseEntity<T> withBody(ResponseEntity<?> response, T body) {
    return new ResponseEntity<>(body, response.getHeaders(), response.getStatusCode());
  }

  static boolean isNotFound(RestClientResponseException response) {
    return response.getStatusCode().value() == 404;
  }

  static ClientErrorResponse toErrorResponse(RestClientResponseException ex) {
    return new ClientErrorResponse(
        ex.getStatusCode(), ex.getResponseBodyAsString(), ex.getResponseHeaders());
  }
}
