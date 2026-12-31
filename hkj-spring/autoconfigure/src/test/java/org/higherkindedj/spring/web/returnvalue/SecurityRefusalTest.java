// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ch.qos.logback.classic.Level;
import jakarta.servlet.DispatcherType;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.spring.http.ErrorStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A path that Spring Security refuses is answered by Spring Security, as a plain controller method
 * is, rather than written by the handler as a 500.
 */
@WebMvcTest
// MockMvc prints as perform returns, while another thread may still be writing the response
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("Spring Security answers for a returned path it refuses")
class SecurityRefusalTest {

  @Configuration(proxyBeanMethods = false)
  @Import({RefusalController.class, Secured.class})
  @EnableMethodSecurity
  @EnableWebSecurity
  static class SliceConfiguration {

    @Bean
    UserDetailsService users() {
      return new InMemoryUserDetailsManager(
          User.withUsername("bob").password("{noop}secret").roles("USER").build());
    }

    @Bean
    SecurityFilterChain everyoneMayAsk(HttpSecurity http) throws Exception {
      return http.authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
          .httpBasic(Customizer.withDefaults())
          // Set on the request's thread as a path may be writing, and MockMvc's response is not
          // thread-safe
          .headers(headers -> headers.disable())
          .build();
    }

    /** What Spring Boot's own security module registers: the filter, on every dispatch. */
    @Bean
    DelegatingFilterProxyRegistrationBean securityFilter() {
      var registration = new DelegatingFilterProxyRegistrationBean("springSecurityFilterChain");
      registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
      return registration;
    }
  }

  /** A method that Spring Security admits only an administrator to. */
  static class Secured {
    @PreAuthorize("hasRole('ADMIN')")
    public String call() {
      return "admitted";
    }
  }

  /** A refusal that declares a status of its own, which the handler still writes. */
  @ErrorStatus(404)
  static class DeclaredRefusal extends AccessDeniedException {
    DeclaredRefusal() {
      super("declared");
    }
  }

  @RestController
  static class RefusalController {

    private final Secured secured;

    RefusalController(Secured secured) {
      this.secured = secured;
    }

    @GetMapping("/plain")
    String plain() {
      return secured.call();
    }

    @GetMapping("/io")
    IOPath<String> io() {
      return Path.io(secured::call);
    }

    @GetMapping("/try")
    TryPath<String> tryPath() {
      return Path.tryOf(secured::call);
    }

    @GetMapping("/future")
    CompletableFuturePath<String> future() {
      SecurityContext context = SecurityContextHolder.getContext();
      return Path.future(
          CompletableFuture.supplyAsync(
              () -> {
                SecurityContextHolder.setContext(context);
                try {
                  return secured.call();
                } finally {
                  SecurityContextHolder.clearContext();
                }
              }));
    }

    @GetMapping("/vtask")
    VTaskPath<String> vtask() {
      return Path.vtask(secured::call);
    }

    @GetMapping("/stream")
    VStreamPath<String> stream() {
      return Path.vstream(VStream.of("element").map(_ -> secured.call()));
    }

    @GetMapping("/bad-credentials")
    VTaskPath<String> badCredentials() {
      return Path.vtask(
          () -> {
            throw new BadCredentialsException("bad credentials");
          });
    }

    @GetMapping("/declared")
    IOPath<String> declared() {
      return Path.io(
          () -> {
            throw new DeclaredRefusal();
          });
    }

    @GetMapping("/stream-second")
    VStreamPath<String> streamSecond() {
      return Path.vstream(
          VStream.of("first").concat(VStream.of("second").map(_ -> secured.call())));
    }
  }

  @Autowired private MockMvc mockMvc;

  @ParameterizedTest
  @ValueSource(strings = {"/plain", "/io", "/try", "/future", "/vtask", "/stream"})
  @DisplayName("a signed-in caller without the role gets a 403 with an empty body")
  void signedInWithoutTheRole(String url) throws Exception {
    MvcResult result = finished(asBob(url));

    assertThat(result.getResponse().getStatus()).isEqualTo(403);
    assertThat(result.getResponse().getContentAsString()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"/plain", "/io", "/try", "/future", "/vtask", "/stream"})
  @DisplayName("a caller who has not signed in gets a 401 asking for credentials")
  void notSignedIn(String url) throws Exception {
    MvcResult result = finished(mockMvc.perform(get(url)).andReturn());

    assertThat(result.getResponse().getStatus()).isEqualTo(401);
    assertThat(result.getResponse().getHeader("WWW-Authenticate")).isNotNull();
  }

  @Test
  @DisplayName("an authentication failure in a VTaskPath gets a 401")
  void badCredentials() throws Exception {
    MvcResult result = finished(asBob("/bad-credentials"));

    assertThat(result.getResponse().getStatus()).isEqualTo(401);
  }

  @Test
  @DisplayName("a refusal that declares its own status is still written with it")
  void declaredStatusIsWritten() throws Exception {
    MvcResult result = finished(asBob("/declared"));

    assertThat(result.getResponse().getStatus()).isEqualTo(404);
  }

  @Test
  @DisplayName("a stream refused at its second element keeps its 200 and ends with an error event")
  void refusedAtSecondElement() throws Exception {
    MvcResult result = finished(asBob("/stream-second"));

    assertThat(result.getResponse().getStatus()).isEqualTo(200);
    assertThat(result.getResponse().getContentAsString())
        .contains("data: \"first\"", "event: error");
  }

  @Test
  @DisplayName("a refusal through an IOPath is one WARN line")
  void ioRefusalLogsOneWarn() throws Exception {
    try (CapturedLog log = CapturedLog.of(IOPathReturnValueHandler.class)) {
      finished(asBob("/io"));

      assertThat(log.events()).hasSize(1);
      assertThat(log.events().get(0).getLevel()).isEqualTo(Level.WARN);
    }
  }

  @Test
  @DisplayName("a refusal through a CompletableFuturePath is one WARN line")
  void futureRefusalLogsOneWarn() throws Exception {
    try (CapturedLog log = CapturedLog.of(CompletableFuturePathReturnValueHandler.class)) {
      finished(asBob("/future"));

      assertThat(log.events()).hasSize(1);
      assertThat(log.events().get(0).getLevel()).isEqualTo(Level.WARN);
    }
  }

  @Test
  @DisplayName("a refusal through a VTaskPath is one WARN line")
  void vtaskRefusalLogsOneWarn() throws Exception {
    try (CapturedLog log = CapturedLog.of(VTaskPathReturnValueHandler.class)) {
      finished(asBob("/vtask"));

      assertThat(log.events()).hasSize(1);
      assertThat(log.events().get(0).getLevel()).isEqualTo(Level.WARN);
    }
  }

  @Test
  @DisplayName("a refusal through a VStreamPath is one WARN line")
  void streamRefusalLogsOneWarn() throws Exception {
    try (CapturedLog log = CapturedLog.of(VStreamPathReturnValueHandler.class)) {
      finished(asBob("/stream"));

      assertThat(log.events()).hasSize(1);
      assertThat(log.events().get(0).getLevel()).isEqualTo(Level.WARN);
    }
  }

  private MvcResult asBob(String url) throws Exception {
    String credentials =
        Base64.getEncoder().encodeToString("bob:secret".getBytes(StandardCharsets.UTF_8));
    return mockMvc.perform(get(url).header("Authorization", "Basic " + credentials)).andReturn();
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
