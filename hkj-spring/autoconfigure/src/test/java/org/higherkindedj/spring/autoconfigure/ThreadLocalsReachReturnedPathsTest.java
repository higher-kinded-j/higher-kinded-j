// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.Par;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The logging MDC and Spring Security's context, which a servlet filter sets round a request, reach
 * the path a controller returns and each task it forks.
 */
@WebMvcTest
// MockMvc prints as perform returns, while another thread may still be writing the response
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("A returned path holds the request's MDC and Spring Security context")
class ThreadLocalsReachReturnedPathsTest {

  private static final String TRACE_HEADER = "X-Trace-Id";

  @Configuration(proxyBeanMethods = false)
  @Import({ThreadLocalsController.class, Secured.class})
  @EnableMethodSecurity
  static class SliceConfiguration {

    @Bean
    Filter threadLocalFilter() {
      return (request, response, chain) -> {
        String traceId = ((HttpServletRequest) request).getHeader(TRACE_HEADER);
        if (traceId == null) {
          chain.doFilter(request, response);
          return;
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("ada", null, "ROLE_USER"));
        SecurityContextHolder.setContext(context);
        MDC.put("traceId", traceId);
        try {
          chain.doFilter(request, response);
        } finally {
          MDC.clear();
          SecurityContextHolder.clearContext();
        }
      };
    }
  }

  /** A method that Spring Security admits only an authenticated caller to. */
  static class Secured {
    @PreAuthorize("isAuthenticated()")
    public String call() {
      return "admitted";
    }
  }

  @RestController
  static class ThreadLocalsController {

    /** What each stream's finaliser read. */
    static final BlockingQueue<String> FINALISED = new LinkedBlockingQueue<>();

    private final Secured secured;

    ThreadLocalsController(Secured secured) {
      this.secured = secured;
    }

    @GetMapping("/step")
    VTaskPath<String> step() {
      return Path.vtask(ThreadLocalsController::read);
    }

    @GetMapping("/forks")
    VTaskPath<List<String>> forks() {
      return Path.vtask(ThreadLocalsController::read)
          .zipWith(Path.vtask(ThreadLocalsController::read), List::of);
    }

    @GetMapping("/secured-forks")
    VTaskPath<List<String>> securedForks() {
      return Path.vtask(secured::call).zipWith(Path.vtask(secured::call), List::of);
    }

    @GetMapping("/stream")
    VStreamPath<String> stream() {
      return Path.vstream(VStream.of("first", "second"))
          .map(element -> element + " " + read())
          .onFinalize(VTask.exec(() -> FINALISED.add(read())));
    }

    @GetMapping("/fork-changes-user")
    VTaskPath<String> forkChangesUser() {
      VTask<String> changesUser =
          VTask.of(
              () -> {
                SecurityContextHolder.getContext()
                    .setAuthentication(new TestingAuthenticationToken("eve", null));
                return read();
              });
      return Path.vtask(
          () ->
              Par.map2(changesUser, VTask.succeed("unused"), (fork, _) -> fork).run()
                  + ", then "
                  + read());
    }

    private static String read() {
      Authentication user = SecurityContextHolder.getContext().getAuthentication();
      return "mdc=" + MDC.get("traceId") + " user=" + (user == null ? "none" : user.getName());
    }
  }

  @Autowired private MockMvc mockMvc;

  @Test
  @DisplayName("a returned path's step holds the request's MDC and user")
  void theStepHoldsThem() throws Exception {
    assertThat(body("/step")).isEqualTo("\"mdc=req-7 user=ada\"");
  }

  @Test
  @DisplayName("both forks of a parallel step hold them too")
  void eachForkHoldsThem() throws Exception {
    assertThat(body("/forks")).isEqualTo("[\"mdc=req-7 user=ada\",\"mdc=req-7 user=ada\"]");
  }

  @Test
  @DisplayName("a @PreAuthorize method admits the request's user in each fork")
  void methodSecurityAdmitsTheUserInEachFork() throws Exception {
    assertThat(body("/secured-forks")).isEqualTo("[\"admitted\",\"admitted\"]");
  }

  @Test
  @DisplayName("each element of a stream, and its finaliser, hold them")
  void aStreamHoldsThem() throws Exception {
    ThreadLocalsController.FINALISED.clear();

    assertThat(body("/stream"))
        .contains("data: \"first mdc=req-7 user=ada\"", "data: \"second mdc=req-7 user=ada\"");
    assertThat(ThreadLocalsController.FINALISED.poll(5, TimeUnit.SECONDS))
        .isEqualTo("mdc=req-7 user=ada");
  }

  @Test
  @DisplayName("a fork that changes its user leaves the path's alone")
  void aForkChangesOnlyItsOwnContext() throws Exception {
    assertThat(body("/fork-changes-user"))
        .isEqualTo("\"mdc=req-7 user=eve, then mdc=req-7 user=ada\"");
  }

  @Test
  @DisplayName("a request with nothing set gives a path that holds nothing")
  void nothingSetHoldsNothing() throws Exception {
    MvcResult result = finished(mockMvc.perform(get("/step")).andReturn());

    assertThat(result.getResponse().getContentAsString()).isEqualTo("\"mdc=null user=none\"");
  }

  private String body(String url) throws Exception {
    MvcResult result =
        finished(mockMvc.perform(get(url).header(TRACE_HEADER, "req-7")).andReturn());
    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    return result.getResponse().getContentAsString();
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
