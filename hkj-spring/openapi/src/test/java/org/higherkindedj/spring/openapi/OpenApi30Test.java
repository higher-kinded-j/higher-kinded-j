// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    classes = ShopApplication.class,
    properties = {
      "springdoc.api-docs.version=openapi_3_0",
      // A failure status that is also the timeout's, with a different body
      "hkj.web.vtask-failure-status=504",
      "hkj.web.vtask-include-exception-details=true"
    })
@AutoConfigureMockMvc
@DisplayName("An OpenAPI 3.0 document")
class OpenApi30Test {

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @Test
  @DisplayName("Writes each schema's type, and Unit as nullable")
  void thirtyForms() throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);

    assertThat(doc.root().path("openapi").asString()).startsWith("3.0");
    assertThat(doc.json("get", "/shop/items/{kind}", "404").path("type").asString())
        .isEqualTo("object");
    assertThat(
            doc.component("Report")
                .path("properties")
                .path("acknowledged")
                .path("nullable")
                .asBoolean())
        .isTrue();
  }

  @Test
  @DisplayName("Joins two failures at one status into one response")
  void failuresShareAStatus() throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);

    assertThat(doc.response("get", "/shop/vtask", "504").path("description").asString())
        .startsWith("The request failed. Some failures carry a status of their own")
        .endsWith("; Timed out");
    assertThat(doc.json("get", "/shop/vtask", "504").path("anyOf")).hasSize(2);
  }
}
