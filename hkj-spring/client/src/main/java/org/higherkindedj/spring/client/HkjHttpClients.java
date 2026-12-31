// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import org.higherkindedj.hkt.resilience.RetryPolicy;
import org.jspecify.annotations.Nullable;
import org.springframework.web.client.ResourceAccessException;

/**
 * Retry for a generated {@link HkjHttpClient} client, applied to the calls that are safe to repeat.
 *
 * <p>{@code withRetry} gives a copy of the client that repeats each method whose HTTP method makes
 * it safe to repeat, and sends every other method once, as RFC 9110 section 9.2.2 defines it: GET,
 * HEAD, OPTIONS, TRACE, PUT and DELETE are repeated, and POST and PATCH are not. {@link Idempotent}
 * says otherwise for a method where the HTTP method gives the wrong answer. One client then serves
 * both kinds of call, and none of them can be repeated by mistake:
 *
 * <pre>{@code
 * OrderApi orders =
 *     HkjHttpClients.withRetry(
 *         orderApi,
 *         response -> response.statusValue() == 429 || response.statusValue() == 503,
 *         RetryPolicy.exponentialBackoffWithJitter(3, Duration.ofMillis(100))
 *             .retryIf(HkjHttpClients::isTransportFailure)  // a dropped connection, say
 *             .delayFrom(RetryAfterHint::read)              // as long as the server asks
 *             .withMaxDelay(Duration.ofSeconds(30)));       // but never more than 30 seconds
 *
 * orders.find(id);      // a GET: repeated after a 503, or a transport failure
 * orders.place(draft);  // a POST: sent once
 * }</pre>
 *
 * <p>The copy repeats the HTTP exchange before an error response is decoded. A method returning a
 * {@code VTaskPath} repeats it each time its task runs. A method returning an {@code EitherPath} or
 * a {@code MaybePath} repeats it before it returns, waiting on the calling thread.
 *
 * <p>An error response is repeated only when {@code retryOn} selects it. Once the attempts run out,
 * or an interrupt stops the wait, the last one is decoded as the client decodes any, into a {@code
 * Left}, say. Any other failure the exchange throws is repeated as the policy's predicate says,
 * which with no {@code retryIf} selects every one. Once the attempts run out, that failure is
 * thrown in a {@code RetryExhaustedException}, whose cause it is. A failure that reports an
 * interrupt is never repeated. Each attempt sends the same arguments, so a method whose body can be
 * read once, such as an {@code InputStreamResource}, belongs under {@code @Idempotent(false)}. So
 * does one whose HTTP method your own {@code HttpServiceArgumentResolver} or {@code
 * HttpRequestValues.Processor} changes on each call, since the processor reads only its
 * annotations.
 *
 * <p>Some failures show that a request never left, such as a refused connection. After one, a POST
 * is as safe to send again as a GET. {@link #withRetry(Object, Predicate, RetryPolicy,
 * RetryPolicy)} gives a copy that does so, and says what the client must not do for that to be
 * right.
 *
 * <p>The copy is as stateless and thread-safe as the client, and cheap to make, so make it once,
 * where it is used. {@code retryOn} and the policy's predicate, listener and hint run on the thread
 * that runs the exchange, so make them safe to run on many threads at once. A copy given to {@code
 * withRetry} again takes the new retry in place of its own. The client given is left as it is.
 *
 * <p>A client {@code withRetry} cannot copy comes back unchanged. That is one the processor did not
 * generate, such as a mock of the client's interface or a hand-written decorator, and a proxy, such
 * as one Spring makes for a {@code @Lazy} injection point or an aspect. Give {@code withRetry} the
 * generated client, then decorate the copy. For a {@code @Lazy} injection point, inject an {@code
 * ObjectProvider} of the client, and make the copy from what its {@code getObject()} gives on first
 * use.
 */
public final class HkjHttpClients {

  /**
   * The other clients' exceptions that only a request that never left fails with. They are matched
   * by name, so that each client stays optional.
   */
  private static final Set<String> NEVER_SENT =
      Set.of(
          "org.apache.hc.client5.http.ConnectTimeoutException",
          "org.apache.hc.core5.http.ConnectionRequestTimeoutException",
          "reactor.netty.internal.shaded.reactor.pool.PoolAcquireTimeoutException");

  /** Netty's read and write timeouts' own superclass, which is unchecked. */
  private static final Set<String> NETTY_TIMEOUT =
      Set.of("io.netty.handler.timeout.TimeoutException");

  private HkjHttpClients() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * A copy of the client that repeats a call that is safe to repeat when its exchange throws a
   * failure the policy selects, or returns an error response {@code retryOn} selects. The policy's
   * predicate is not asked about an error response. To repeat thrown failures alone, select no
   * response: {@code withRetry(client, _ -> false, policy)}.
   *
   * @param client a generated client, as injected; must not be null
   * @param retryOn selects the error responses worth repeating, such as a 429 or a 503; must not be
   *     null
   * @param policy how many attempts, how long between them, and which thrown failures to repeat:
   *     every one unless narrowed, as {@link #isTransportFailure} narrows it; must not be null
   * @param <C> the client's type
   * @return a copy of a generated client, or {@code client} itself when {@code withRetry} cannot
   *     copy it
   * @throws NullPointerException if any argument is null
   * @throws IllegalStateException if a {@link GeneratedHttpClient} the processor did not write,
   *     such as a hand-written one or a mock of a generated class, gives back a copy that is not of
   *     its own class
   */
  public static <C> C withRetry(
      C client, Predicate<? super ClientErrorResponse> retryOn, RetryPolicy policy) {
    Objects.requireNonNull(client, "client must not be null");
    return copy(client, ExchangeRetry.of(retryOn, policy));
  }

  /**
   * A copy of the client that repeats what {@link #withRetry(Object, Predicate, RetryPolicy)}'s
   * does, and also sends a call that is not safe to repeat, such as a POST, again when its request
   * never left.
   *
   * <p>Such a call is repeated only after a failure that shows no server read it: the connection
   * was refused, the host did not resolve, the connect timed out, or no pooled connection came free
   * in time. {@code unsentPolicy}'s predicate can narrow that, and never widen it. Any other
   * failure, such as a read timeout, ends the call at once, and so does an error response. So do
   * the few that a client reports as it reports a read timeout: a connect timeout from Spring's
   * simple request factory or from Jetty, and Jetty's wait for a connection. A method that is safe
   * to repeat goes by {@code retryOn} and {@code policy} alone, and one marked
   * {@code @Idempotent(false)} is always sent once.
   *
   * <p><b>Use it only where one call sends one request.</b> Anything that sends a second request
   * inside one call can hide that a server read the first: the second is refused, and the failure
   * looks like that of a request that never left. So the client must follow no redirects, as {@code
   * spring.http.clients.redirects=dont-follow} has it. HttpClient 5 must not retry by itself, as it
   * does after a 503 unless built with {@code disableAutomaticRetries()}. And no interceptor may
   * send again.
   *
   * <p>Each attempt sends the same arguments, so mark a method whose body can be read only once
   * {@code @Idempotent(false)}, whatever its HTTP method.
   *
   * <p>Generate the client again to use this. One generated by an earlier release never asks its
   * retry about a POST, so {@code unsentPolicy} does nothing there.
   *
   * @param client a generated client, as injected; must not be null
   * @param retryOn selects the error responses worth repeating, for a call that is safe to repeat;
   *     must not be null
   * @param policy how to repeat a call that is safe to repeat; must not be null
   * @param unsentPolicy how many attempts, and how long between them, for any other call whose
   *     request never left; must not be null
   * @param <C> the client's type
   * @return a copy of a generated client, or {@code client} itself when {@code withRetry} cannot
   *     copy it
   * @throws NullPointerException if any argument is null
   * @throws IllegalStateException if a {@link GeneratedHttpClient} the processor did not write
   *     gives back a copy that is not of its own class
   */
  public static <C> C withRetry(
      C client,
      Predicate<? super ClientErrorResponse> retryOn,
      RetryPolicy policy,
      RetryPolicy unsentPolicy) {
    Objects.requireNonNull(client, "client must not be null");
    return copy(client, ExchangeRetry.of(retryOn, policy, unsentPolicy));
  }

  private static <C> C copy(C client, ExchangeRetry retry) {
    // A proxy reaches the client inside it, whose copy would run without the proxy's advice
    if (client instanceof GeneratedHttpClient<?> generated
        && !Proxy.isProxyClass(client.getClass())) {
      Object copy = generated.withExchangeRetry(retry);
      if (!client.getClass().isInstance(copy)) {
        throw new IllegalStateException(
            client.getClass().getName()
                + ".withExchangeRetry gave "
                + (copy == null ? "null" : "a " + copy.getClass().getName())
                + ", not a copy of its own class");
      }
      @SuppressWarnings("unchecked") // checked: the copy is of the client's own class
      C typed = (C) copy;
      return typed;
    }
    return client;
  }

  /**
   * Whether a failure is a failure to reach the server or to read its answer: Spring's {@code
   * ResourceAccessException}, or a failure caused by an {@code IOException} or a Netty timeout
   * anywhere in its chain, such as a connection reset while a body is read. It is a predicate for a
   * policy, {@code retryIf(HkjHttpClients::isTransportFailure)}.
   *
   * <p>A body that is not valid JSON is no transport failure, as Jackson 3 reports it unchecked,
   * and nor is a failure that reports an interrupt, which the copy never repeats: one with an
   * {@code InterruptedException} in its chain, or an {@code InterruptedIOException} of that class
   * alone, as Jetty reports one, and not of a subclass, which reports a timeout. Some failures it
   * selects fail again however often they are sent, such as a certificate the client does not
   * trust, or a missing file a body names, so the policy's attempts bound what they cost.
   *
   * @param failure the failure an exchange threw; must not be null
   * @return whether the failure is a transport failure
   * @throws NullPointerException if failure is null
   */
  public static boolean isTransportFailure(Throwable failure) {
    Objects.requireNonNull(failure, "failure must not be null");
    List<Throwable> chain = Causes.of(failure);
    return !Causes.reportsInterrupt(chain)
        && chain.stream()
            .anyMatch(
                cause ->
                    cause instanceof ResourceAccessException
                        || cause instanceof IOException
                        || isNamed(cause, NETTY_TIMEOUT));
  }

  /**
   * Whether a failure shows that the request never left, so that no server read it. It selects only
   * classes that mean this in every client. A {@code SocketTimeoutException}, say, is a connect
   * timeout in one and a read timeout in another, and a wrong yes would repeat an order where a
   * missed one only leaves it unrepeated.
   *
   * <p>It cannot tell a request the client sent by itself, after a redirect say, from the first, so
   * it is right only where one call sends one request, and is no part of the public API.
   */
  static boolean neverSent(Throwable failure) {
    List<Throwable> chain = Causes.of(failure);
    return !Causes.reportsInterrupt(chain)
        && chain.stream()
            .anyMatch(
                cause ->
                    cause instanceof ConnectException
                        || cause instanceof UnknownHostException
                        || isNamed(cause, NEVER_SENT));
  }

  /** Whether a failure's class, or one it extends, has one of the names, so no client is needed. */
  private static boolean isNamed(Throwable cause, Set<String> names) {
    for (@Nullable Class<?> type = cause.getClass(); type != null; type = type.getSuperclass()) {
      if (names.contains(type.getName())) {
        return true;
      }
    }
    return false;
  }
}
