// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.Principal;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.context.RequestContext;
import org.higherkindedj.hkt.context.SecurityContext;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.http.ErrorStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What a servlet filter binds round a request reaches the path a controller returns, whichever
 * thread the starter runs it on: every registered key, and nothing else.
 */
@WebMvcTest
// MockMvc prints as perform returns, while another thread may still be writing the response
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("A returned path sees the registered keys a servlet filter binds")
class RequestKeysReachReturnedPathsTest {

  private static final String TRACE_HEADER = "X-Trace-Id";
  private static final String ROLE_HEADER = "X-Role";

  /** A key of the application's own, registered as its Javadoc says to. */
  private static final ScopedValue<String> TENANT = ScopedValue.newInstance();

  /** A key of the application's own that nothing registers. */
  private static final ScopedValue<String> UNREGISTERED = ScopedValue.newInstance();

  private static final ThreadLocal<String> THREAD_LOCAL = new ThreadLocal<>();

  /**
   * A thread-local of the application's own, registered for forks to hold. It stays registered for
   * the rest of the test run, as an application's would; only this class's filter sets it.
   */
  private static final ThreadLocal<String> REGION = new ThreadLocal<>();

  static {
    ContextPropagation.register(TENANT);
    ContextPropagation.registerThreadLocal(REGION);
  }

  @Configuration(proxyBeanMethods = false)
  @Import(ContextController.class)
  static class SliceConfiguration {

    @Bean
    Filter bindingFilter() {
      return (request, response, chain) -> {
        HttpServletRequest http = (HttpServletRequest) request;
        String traceId = http.getHeader(TRACE_HEADER);
        if (traceId == null) {
          chain.doFilter(request, response);
          return;
        }
        Principal principal = () -> "ada";
        THREAD_LOCAL.set(traceId);
        REGION.set("eu-west");
        try {
          ScopedValue.where(RequestContext.TRACE_ID, traceId)
              .where(SecurityContext.PRINCIPAL, principal)
              .where(SecurityContext.ROLES, Set.of(http.getHeader(ROLE_HEADER)))
              .where(TENANT, "acme")
              .where(UNREGISTERED, "acme")
              .run(() -> proceed(chain, request, response));
        } finally {
          THREAD_LOCAL.remove();
          REGION.remove();
        }
      };
    }

    private static void proceed(
        FilterChain chain, ServletRequest request, ServletResponse response) {
      try {
        chain.doFilter(request, response);
      } catch (IOException | ServletException e) {
        throw new IllegalStateException(e);
      }
    }
  }

  @ErrorStatus(403)
  static class RefusedException extends RuntimeException {
    RefusedException(Throwable cause) {
      super(cause);
    }
  }

  /** An element no serialiser can write, so the starter closes the stream with the rest unread. */
  public static class Unwritable {
    public String getValue() {
      throw new IllegalStateException("cannot be written");
    }
  }

  @RestController
  static class ContextController {

    /** What each stream's finaliser read. */
    static final BlockingQueue<String> FINALISED = new LinkedBlockingQueue<>();

    @GetMapping("/io")
    IOPath<String> io() {
      return Path.io(ContextController::request);
    }

    @GetMapping("/vtask")
    VTaskPath<String> vtask() {
      return Path.vtask(ContextController::request);
    }

    @GetMapping("/vtask/step")
    VTaskPath<String> step() {
      return Path.vtaskPure("ignored").map(_ -> request());
    }

    @GetMapping("/vtask/timeout")
    VTaskPath<String> timeout() {
      return Path.vtask(ContextController::request).withTimeout(Duration.ofSeconds(5));
    }

    @GetMapping("/vtask/forks")
    VTaskPath<List<String>> forks() {
      return Path.vtask(ContextController::request)
          .zipWith(Path.vtask(ContextController::request), List::of);
    }

    @GetMapping("/vtask/own-keys")
    VTaskPath<List<String>> ownKeys() {
      return Path.vtask(ContextController::own)
          .zipWith(Path.vtask(ContextController::own), List::of)
          .map(forks -> List.of(own(), forks.get(0), forks.get(1)));
    }

    @GetMapping("/vtask/admin")
    VTaskPath<String> admin() {
      return Path.vtask(() -> SecurityContext.requireRole("ADMIN").map(_ -> "welcome").run())
          .mapError(
              failure ->
                  failure instanceof SecurityContext.UnauthorisedException
                      ? new RefusedException(failure)
                      : failure);
    }

    @GetMapping("/vstream")
    VStreamPath<String> stream() {
      return Path.vstream(VStream.of("first", "second"))
          .map(element -> element + " " + request() + " " + own())
          .onFinalize(VTask.exec(() -> FINALISED.add(request())));
    }

    @GetMapping("/vstream/unwritable")
    VStreamPath<Unwritable> unwritable() {
      return Path.vstream(VStream.of(new Unwritable(), new Unwritable()))
          .onFinalize(VTask.exec(() -> FINALISED.add(request())));
    }

    private static String request() {
      return RequestContext.TRACE_ID.orElse("no trace")
          + " "
          + (SecurityContext.PRINCIPAL.isBound()
              ? SecurityContext.PRINCIPAL.get().getName()
              : "no user");
    }

    private static String own() {
      return TENANT.orElse("no tenant")
          + ", "
          + UNREGISTERED.orElse("unregistered does not cross")
          + ", "
          + (THREAD_LOCAL.get() == null ? "nor does a ThreadLocal" : THREAD_LOCAL.get())
          + ", "
          + Objects.toString(REGION.get(), "no region");
    }
  }

  @Autowired private MockMvc mockMvc;

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/io", "/vtask", "/vtask/step", "/vtask/timeout"})
  @DisplayName("the request's trace id and user reach the path")
  void theRequestReachesThePath(String url) throws Exception {
    assertThat(body(url, "req-7")).isEqualTo("\"req-7 ada\"");
  }

  @Test
  @DisplayName("both forks of a parallel step read them too")
  void theRequestReachesEveryFork() throws Exception {
    assertThat(body("/vtask/forks", "req-7")).isEqualTo("[\"req-7 ada\",\"req-7 ada\"]");
  }

  @Test
  @DisplayName(
      "a key or ThreadLocal of the application's own crosses when it is registered, and only then")
  void onlyWhatIsRegisteredCrosses() throws Exception {
    String own = "\"acme, unregistered does not cross, nor does a ThreadLocal, eu-west\"";

    assertThat(body("/vtask/own-keys", "req-7")).isEqualTo("[" + own + "," + own + "," + own + "]");
  }

  @Test
  @DisplayName("each element of a stream, and its finaliser, read them")
  void theRequestReachesAStream() throws Exception {
    ContextController.FINALISED.clear();

    assertThat(body("/vstream", "req-7"))
        .contains(
            "data: \"first req-7 ada acme, unregistered does not cross, nor does a ThreadLocal,"
                + " eu-west\"",
            "data: \"second req-7 ada acme, unregistered does not cross, nor does a ThreadLocal,"
                + " eu-west\"");
    assertThat(ContextController.FINALISED.poll(5, TimeUnit.SECONDS)).isEqualTo("req-7 ada");
  }

  @Test
  @DisplayName("the finaliser of a stream the starter closes early reads them")
  void theRequestReachesAStreamClosedEarly() throws Exception {
    ContextController.FINALISED.clear();

    assertThat(body("/vstream/unwritable", "req-7")).contains("event: error");
    assertThat(ContextController.FINALISED.poll(5, TimeUnit.SECONDS)).isEqualTo("req-7 ada");
  }

  @Test
  @DisplayName(
      "a role check in a returned path admits a user who holds the role, and refuses others")
  void aRoleCheckInAReturnedPathWorks() throws Exception {
    MvcResult admitted = perform("/vtask/admin", "req-7", "ADMIN");
    MvcResult refused = perform("/vtask/admin", "req-8", "USER");

    assertThat(admitted.getResponse().getStatus()).isEqualTo(200);
    assertThat(admitted.getResponse().getContentAsString()).isEqualTo("\"welcome\"");
    assertThat(refused.getResponse().getStatus()).isEqualTo(403);
  }

  @Test
  @DisplayName(
      "each request's path reads its own request, and one with nothing bound reads nothing")
  void eachPathReadsItsOwnRequest() throws Exception {
    assertThat(body("/vtask", "req-7")).isEqualTo("\"req-7 ada\"");
    assertThat(body("/vtask", "req-8")).isEqualTo("\"req-8 ada\"");
    assertThat(finished(mockMvc.perform(get("/vtask")).andReturn()).getResponse())
        .satisfies(
            response ->
                assertThat(response.getContentAsString()).isEqualTo("\"no trace no user\""));
  }

  private String body(String url, String traceId) throws Exception {
    MvcResult result = perform(url, traceId, "USER");
    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    return result.getResponse().getContentAsString();
  }

  private MvcResult perform(String url, String traceId, String role) throws Exception {
    return finished(
        mockMvc
            .perform(get(url).header(TRACE_HEADER, traceId).header(ROLE_HEADER, role))
            .andReturn());
  }

  /** The finished exchange, once the starter has written the response on a thread of its own. */
  private MvcResult finished(MvcResult started) throws Exception {
    if (!started.getRequest().isAsyncStarted()) {
      return started;
    }
    started.getAsyncResult(5000);
    return mockMvc.perform(asyncDispatch(started)).andReturn();
  }
}
