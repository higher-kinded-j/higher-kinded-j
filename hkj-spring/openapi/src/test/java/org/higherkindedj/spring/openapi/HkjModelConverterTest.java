// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = ShopApplication.class)
@AutoConfigureMockMvc
@DisplayName("HkjModelConverter")
class HkjModelConverterTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  private JsonNode report;
  private ShopDocument doc;

  @BeforeEach
  void fetch() throws Exception {
    doc = ShopDocument.fetch(mockMvc, jsonMapper);
    report = doc.component("Report").path("properties");
  }

  @Test
  @DisplayName("Describes a nested Either as isRight with left or right")
  void either() {
    JsonNode shapes = report.path("lookups").path("items").path("oneOf");

    assertThat(shapes).hasSize(2);
    assertThat(shapes.get(0).path("properties").path("isRight").path("enum").get(0).asBoolean())
        .isFalse();
    assertThat(shapes.get(0).path("properties").has("left")).isTrue();
    assertThat(shapes.get(1).path("properties").path("isRight").path("enum").get(0).asBoolean())
        .isTrue();
    assertThat(shapes.get(1).path("properties").path("right").path("$ref").asString())
        .isEqualTo("#/components/schemas/Item");
  }

  @Test
  @DisplayName(
      "Lists a nested sealed type's variants with anyOf, which a body matches one or more of")
  void nestedSealedAnyOf() {
    JsonNode left =
        report.path("lookups").path("items").path("oneOf").get(0).path("properties").path("left");

    assertThat(left.has("anyOf")).isTrue();
    assertThat(left.has("oneOf")).isFalse();
  }

  @Test
  @DisplayName("Describes a NonEmptyList as an array with at least one item")
  void nonEmptyList() {
    JsonNode tags = report.path("tags");

    assertThat(tags.path("type").asString()).isEqualTo("array");
    assertThat(tags.path("minItems").asInt()).isEqualTo(1);
    assertThat(tags.path("items").path("type").asString()).isEqualTo("string");
  }

  @Test
  @DisplayName("Describes a nested Validated as valid with value or errors")
  void validated() {
    JsonNode shapes = report.path("score").path("oneOf");

    assertThat(shapes.get(0).path("properties").path("valid").path("enum").get(0).asBoolean())
        .isFalse();
    assertThat(shapes.get(0).path("properties").path("errors").path("type").asString())
        .isEqualTo("array");
    assertThat(shapes.get(1).path("properties").path("value").path("type").asString())
        .isEqualTo("integer");
  }

  @Test
  @DisplayName("Describes a nested EitherOrBoth tagged by kind")
  void eitherOrBoth() {
    JsonNode shapes = report.path("partial").path("oneOf");

    assertThat(shapes).hasSize(3);
    assertThat(shapes.get(2).path("properties").path("kind").path("enum").get(0).asString())
        .isEqualTo("both");
    assertThat(shapes.get(2).path("properties").propertyNames())
        .containsExactly("kind", "left", "right");
  }

  @Test
  @DisplayName("Describes Unit as null")
  void unit() {
    assertThat(report.path("acknowledged").path("type").toString()).contains("null");
  }

  @Test
  @DisplayName("Describes an Either in a ResponseEntity in its wire shape, as Jackson writes it")
  void wrappedEither() {
    JsonNode wrapped = doc.schema("get", "/shop/wrapped", "200", "*/*");

    assertThat(wrapped.path("oneOf").toString()).contains("isRight");
  }
}
