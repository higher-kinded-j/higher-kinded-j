// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example.controller;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.higherkindedj.spring.example.service.UserService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The bean validation bridge in a {@code @WebMvcTest} slice, which loads the starter's web
 * auto-configuration, so a controller's slice test sees the 422 a running application sends.
 */
@WebMvcTest(ValidationController.class)
@DisplayName("ValidationController @WebMvcTest slice")
class ValidationControllerWebMvcSliceTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private UserService userService;

  @Test
  @DisplayName("A failed @Valid body is the located 422, and the service is never called")
  void failedValidBodyIsTheLocated422() throws Exception {
    mockMvc
        .perform(
            post("/api/validation/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"email": "invalid", "firstName": "", "lastName": "Doe"}
                    """))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.valid").value(false))
        .andExpect(jsonPath("$.errors[*].path").value(containsInAnyOrder("email", "firstName")));

    verifyNoInteractions(userService);
  }
}
