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

/**
 * With its handler switched off, a return value is written by Spring's own message converter,
 * through Jackson: an Either in its wire shape. The document leaves such a method as springdoc and
 * the model converter describe it, and with the bean validation bridge switched off, a failed
 * parameter to Spring.
 */
@SpringBootTest(
    classes = ShopApplication.class,
    properties = {
      "hkj.web.either-path-enabled=false",
      "hkj.web.maybe-path-enabled=false",
      "hkj.web.try-path-enabled=false",
      "hkj.web.validation-path-enabled=false",
      "hkj.web.either-or-both-path-enabled=false",
      "hkj.web.io-path-enabled=false",
      "hkj.web.completable-future-path-enabled=false",
      "hkj.web.vtask-path-enabled=false",
      "hkj.web.vstream-path-enabled=false",
      "hkj.web.free-path-enabled=false",
      "hkj.web.bean-validation-bridge-enabled=false"
    })
@AutoConfigureMockMvc
@DisplayName("A handler switched off")
class HandlerSwitchTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @Test
  @DisplayName("Leaves its return type as springdoc and the model converter describe it")
  void leftAsTheWireShape() throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);

    assertThat(doc.codes("get", "/shop/items/{kind}")).doesNotContain("404", "409", "default");
    assertThat(doc.schema("get", "/shop/items/{kind}", "200", "*/*").path("oneOf").toString())
        .contains("isRight");
    for (String path :
        new String[] {
          "/shop/maybe",
          "/shop/try",
          "/shop/warned",
          "/shop/io",
          "/shop/future",
          "/shop/vtask",
          "/shop/free"
        }) {
      assertThat(doc.codes("get", path)).as(path).doesNotContain("404", "504");
      assertThat(doc.response("get", path, "200").path("content").has("application/json"))
          .as(path)
          .isFalse();
    }
    assertThat(doc.codes("post", "/shop/parse")).doesNotContain("422");
    assertThat(doc.codes("get", "/shop/stream")).doesNotContain("504");
    // Spring answers a failed parameter with its own 400, which the document leaves to springdoc
    assertThat(doc.codes("post", "/signup")).doesNotContain("422");
    assertThat(doc.codes("get", "/signup/page")).doesNotContain("422");
  }
}
