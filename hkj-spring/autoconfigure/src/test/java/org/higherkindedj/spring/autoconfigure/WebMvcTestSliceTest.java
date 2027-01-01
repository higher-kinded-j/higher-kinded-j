// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * A {@code @WebMvcTest} slice with no {@code @ImportAutoConfiguration} renders an {@code Either} as
 * the running application does. The starter's {@code AutoConfigureWebMvc.imports} brings in {@link
 * HkjAutoConfiguration} and {@link HkjWebMvcAutoConfiguration}; its {@code
 * AutoConfigureJson.imports} brings in {@link HkjJacksonAutoConfiguration}, which reaches this
 * slice because Boot's {@code AutoConfigureWebMvc} carries {@code AutoConfigureJson}.
 *
 * <p>The nested configuration declares no auto-configuration of its own, so the slice's imports
 * files are the only route by which the three classes can arrive. It is a plain
 * {@code @Configuration}, found as this test's own, so it never answers another test's search for a
 * {@code @SpringBootConfiguration}.
 */
@WebMvcTest
@DisplayName("A @WebMvcTest slice loads the starter's web auto-configuration unprompted")
class WebMvcTestSliceTest {

  @Configuration(proxyBeanMethods = false)
  @Import(UserController.class)
  static class SliceConfiguration {

    /**
     * Settles the controller's future on the way out of the chain, then says whether that wrote the
     * response.
     */
    @Bean
    Filter settlingOnTheWayOut() {
      return (request, response, chain) -> {
        chain.doFilter(request, response);
        if (request.getAttribute(SETTLED_ON_THE_WAY_OUT) instanceof CompletableFuture<?> future) {
          request.removeAttribute(SETTLED_ON_THE_WAY_OUT);
          future.complete(null);
          request.setAttribute(WRITTEN_ON_THE_WAY_OUT, response.isCommitted());
        }
      };
    }
  }

  private static final String SETTLED_ON_THE_WAY_OUT = "settledOnTheWayOut";
  private static final String WRITTEN_ON_THE_WAY_OUT = "writtenOnTheWayOut";

  record UserNotFoundError(String userId) {}

  record Lookup(Either<String, Integer> score) {}

  @RestController
  static class UserController {

    @GetMapping("/users/{id}")
    EitherPath<UserNotFoundError, String> user(@PathVariable("id") String id) {
      return Path.left(new UserNotFoundError(id));
    }

    @GetMapping("/settled-on-the-way-out")
    CompletableFuturePath<String> settledOnTheWayOut(HttpServletRequest request) {
      CompletableFuture<String> future = new CompletableFuture<>();
      request.setAttribute(SETTLED_ON_THE_WAY_OUT, future);
      return Path.future(future.thenApply(_ -> "done"));
    }

    @GetMapping("/lookup")
    EitherPath<UserNotFoundError, Lookup> lookup() {
      return Path.right(new Lookup(Either.right(7)));
    }
  }

  @Autowired private MockMvc mockMvc;

  @Test
  @DisplayName("a Left whose name says NotFound is a 404 carrying the error envelope")
  void leftNotFoundIs404() throws Exception {
    mockMvc
        .perform(get("/users/999"))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.error.userId").value("999"));
  }

  @Test
  @DisplayName("an Either inside the body takes the Jackson module's tagged shape")
  void nestedEitherIsTagged() throws Exception {
    mockMvc
        .perform(get("/lookup"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.score.isRight").value(true))
        .andExpect(jsonPath("$.score.right").value(7));
  }

  @Test
  @DisplayName("a path that finishes inside the filters is written once they have been left")
  void aPathWaitsForTheFilters() throws Exception {
    MvcResult started =
        mockMvc
            .perform(get("/settled-on-the-way-out"))
            .andExpect(request().attribute(WRITTEN_ON_THE_WAY_OUT, false))
            .andReturn();

    mockMvc
        .perform(asyncDispatch(started))
        .andExpect(status().isOk())
        .andExpect(content().string("\"done\""));
  }
}
