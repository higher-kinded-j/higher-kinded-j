// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spring Boot's problem details answer a failed {@code @Valid} body or constrained parameter before
 * the bean validation bridge sees it, so the document lists no 422 for one. A {@code @Validated}
 * controller's failure is an exception they do not take, which the bridge still writes.
 */
@SpringBootTest(
    classes = ShopApplication.class,
    properties = "spring.mvc.problemdetails.enabled=true")
@AutoConfigureMockMvc
@DisplayName("With Spring Boot's problem details on")
class ProblemDetailsTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @Test
  @DisplayName("A failed parameter is Spring's 400, and the document lists no 422 for it")
  void noBridgeResponse() throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);
    int written =
        mockMvc
            .perform(get("/signup/page").param("size", "0"))
            .andReturn()
            .getResponse()
            .getStatus();

    assertThat(written).isEqualTo(400);
    assertThat(doc.codes("get", "/signup/page")).doesNotContain("422");
    assertThat(doc.codes("post", "/signup")).doesNotContain("422");
  }

  @Test
  @DisplayName("A @Validated controller's failure still reaches the bridge, and is listed")
  void proxiedStillBridged() throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);
    int written =
        mockMvc
            .perform(get("/checked/page").param("size", "0"))
            .andReturn()
            .getResponse()
            .getStatus();

    assertThat(written).isEqualTo(422);
    assertThat(doc.codes("get", "/checked/page")).contains("422");
  }
}
