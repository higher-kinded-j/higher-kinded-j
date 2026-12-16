// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.propagation.ContextPropagation;
import org.higherkindedj.hkt.vstream.VStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A registered thread-local that cannot be set on the starter's threads still lets the request be
 * answered, rather than leaving it to wait for its timeout.
 */
@WebMvcTest
@DisplayName("A returned path's request is answered when its context cannot be carried")
class RequestAnsweredWhenContextFailsTest {

  private static final String FRAGILE_HEADER = "X-Fragile";

  // Set on the request's thread by the filter, and never settable anywhere else
  private static final ThreadLocal<String> FRAGILE = new ThreadLocal<>();

  @Configuration(proxyBeanMethods = false)
  @Import(FragileController.class)
  static class SliceConfiguration {

    @Bean
    Filter fragileFilter() {
      return (request, response, chain) -> {
        if (((HttpServletRequest) request).getHeader(FRAGILE_HEADER) == null) {
          chain.doFilter(request, response);
          return;
        }
        FRAGILE.set("held");
        try {
          chain.doFilter(request, response);
        } finally {
          FRAGILE.remove();
        }
      };
    }
  }

  @RestController
  static class FragileController {

    @GetMapping("/fragile/vtask")
    VTaskPath<String> vtask() {
      return Path.vtaskPure("ran");
    }

    @GetMapping("/fragile/vstream")
    VStreamPath<String> vstream() {
      return Path.vstream(VStream.of("ran"));
    }
  }

  @Autowired private MockMvc mockMvc;

  // A value the request's thread holds, which no other thread can be given
  private static ContextPropagation.Registration unsettable() {
    return ContextPropagation.registerThreadLocal(
        FRAGILE::get,
        value -> {
          throw new IllegalStateException("cannot set " + value);
        },
        FRAGILE::remove);
  }

  @Test
  @DisplayName(
      "a VTaskPath fails, and its failure is written, though the writer cannot be given it")
  void aTaskIsAnswered() throws Exception {
    try (ContextPropagation.Registration _ = unsettable()) {
      MvcResult started =
          mockMvc.perform(get("/fragile/vtask").header(FRAGILE_HEADER, "on")).andReturn();
      started.getAsyncResult(5000);
      MvcResult finished = mockMvc.perform(asyncDispatch(started)).andReturn();

      assertThat(finished.getResponse().getStatus()).isEqualTo(500);
    }
  }

  @Test
  @DisplayName(
      "a VStreamPath does not run without its context, and the request ends with the failure")
  void aStreamIsAnswered() throws Exception {
    try (ContextPropagation.Registration _ = unsettable()) {
      MvcResult started =
          mockMvc.perform(get("/fragile/vstream").header(FRAGILE_HEADER, "on")).andReturn();

      assertThat(started.getAsyncResult(5000))
          .isInstanceOf(IllegalStateException.class)
          .hasFieldOrPropertyWithValue("message", "cannot set held");
    }
  }
}
