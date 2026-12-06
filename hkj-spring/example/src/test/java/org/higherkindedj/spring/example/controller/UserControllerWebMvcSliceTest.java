// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example.controller;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.example.config.MappingConfiguration;
import org.higherkindedj.spring.example.domain.DomainError;
import org.higherkindedj.spring.example.domain.User;
import org.higherkindedj.spring.example.domain.UserNotFoundError;
import org.higherkindedj.spring.example.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Canonical slice-test recipe for controllers that return {@code Either} / {@code Validated} /
 * {@code *Path} types from higher-kinded-j.
 *
 * <p>The slice needs no wiring for higher-kinded-j. The starter joins {@code @WebMvcTest} through
 * Spring Boot's slice imports files, so the slice has what the running application has: top-level
 * values are unwrapped, a {@code Left} maps to its status code with the {@code {"success": false,
 * "error": ...}} envelope, and a nested {@code Either} or {@code Validated} takes the Jackson
 * module's tagged shape. The one import below is the application's own {@code
 * MappingConfiguration}, which a slice does not scan.
 *
 * <p>For full-fidelity integration testing, prefer {@code @SpringBootTest + @AutoConfigureMockMvc}
 * (see {@link UserControllerIntegrationTest}). Use this slice recipe when you want fast, focused
 * controller tests without loading the full application context.
 */
@WebMvcTest(UserController.class)
@Import(MappingConfiguration.class)
@DisplayName("UserController @WebMvcTest slice")
class UserControllerWebMvcSliceTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private UserService userService;

  @Test
  @DisplayName("Right(User) is unwrapped to HTTP 200 with the user JSON")
  void rightEitherUnwrappedTo200() throws Exception {
    when(userService.findById("1"))
        .thenReturn(Either.right(new User("1", "alice@example.com", "Alice", "Smith")));

    mockMvc
        .perform(get("/api/users/{id}", "1"))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.id").value("1"))
        .andExpect(jsonPath("$.email").value("alice@example.com"))
        // Top-level Either is unwrapped — the Either wrapper fields must NOT leak.
        .andExpect(jsonPath("$.isRight").doesNotExist())
        .andExpect(jsonPath("$.right").doesNotExist());
  }

  @Test
  @DisplayName("Left(UserNotFoundError) maps to HTTP 404 with tagged error JSON")
  void leftUserNotFoundMapsTo404() throws Exception {
    when(userService.findById("999"))
        .thenReturn(Either.<DomainError, User>left(new UserNotFoundError("999")));

    mockMvc
        .perform(get("/api/users/{id}", "999"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.error").exists())
        .andExpect(jsonPath("$.error.userId").value("999"));
  }
}
