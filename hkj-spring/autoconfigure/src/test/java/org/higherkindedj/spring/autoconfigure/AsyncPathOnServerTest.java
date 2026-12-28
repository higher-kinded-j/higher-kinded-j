// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.higherkindedj.spring.autoconfigure.AsyncPathFromPlainControllerTest.PlainController;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The plain controller of {@link AsyncPathFromPlainControllerTest} on embedded Tomcat, which ends a
 * response only after the second dispatch: one that fails cuts off a stream the handler had already
 * written, and logs an error for every path.
 */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    // Micrometer is on this module's test classpath, without a registry
    properties = "hkj.actuator.metrics-enabled=false")
@DisplayName("On a server, a path from a plain @Controller is answered whole, with no error")
class AsyncPathOnServerTest {

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @Import(PlainController.class)
  static class ServerConfiguration {

    @Bean
    FilterRegistrationBean<DispatchRecorder> dispatchRecorder() {
      var registration = new FilterRegistrationBean<>(new DispatchRecorder());
      registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
      return registration;
    }
  }

  /**
   * Records how each dispatch ended. What a dispatch throws is what the server logs, and a client
   * that has its whole answer never sees it.
   */
  static class DispatchRecorder implements Filter {

    private final BlockingQueue<String> dispatches = new LinkedBlockingQueue<>();

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
        throws IOException, ServletException {
      String ending = "returned";
      try {
        chain.doFilter(request, response);
      } catch (IOException | ServletException | RuntimeException e) {
        ending = "threw " + e;
        throw e;
      } finally {
        dispatches.add(request.getDispatcherType() + " " + ending);
      }
    }

    @Nullable String next() throws InterruptedException {
      return dispatches.poll(5, TimeUnit.SECONDS);
    }
  }

  @AutoClose private final HttpClient client = HttpClient.newHttpClient();
  @LocalServerPort private int port;
  @Autowired private FilterRegistrationBean<DispatchRecorder> recorder;

  @BeforeEach
  void forgetEarlierDispatches() {
    recorder.getFilter().dispatches.clear();
  }

  @ParameterizedTest(name = "{0}")
  @DisplayName("and the second dispatch does nothing")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          /plain/task-number   | 42
          /plain/task-item     | {"name":"x"}
          /plain/future-number | 42
          /plain/future-item   | {"name":"x"}
          /plain/stream-number | data: 1, data: 2, event: complete, data: {"done":true}
          /plain/stream-item   | data: {"name":"x"}, event: complete, data: {"done":true}
          """)
  void answeredWhole(String path, String lines) throws Exception {
    HttpResponse<String> response =
        client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .build(),
            BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(
            response
                .body()
                .lines()
                .filter(line -> !line.isBlank())
                .collect(Collectors.joining(", ")))
        .isEqualTo(lines);
    assertThat(recorder.getFilter().next()).isEqualTo("REQUEST returned");
    assertThat(recorder.getFilter().next()).isEqualTo("ASYNC returned");
  }
}
