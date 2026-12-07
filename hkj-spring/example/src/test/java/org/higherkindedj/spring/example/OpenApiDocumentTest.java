// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The example application's OpenAPI document, as springdoc builds it with hkj-spring-boot-openapi,
 * against a checked-in copy.
 *
 * <p>A change to a controller, an error type or the status configuration changes the document; this
 * test then fails and writes the new document to {@code build/openapi/hkj-spring-example.json}.
 * Read the difference, and copy the file over {@code src/test/resources/openapi/} when it is the
 * change intended.
 */
@SpringBootTest(classes = HkjSpringExampleApplication.class)
@AutoConfigureMockMvc
@DisplayName("The example application's OpenAPI document")
class OpenApiDocumentTest {

  private static final String GOLDEN = "openapi/hkj-spring-example.json";

  /**
   * The responses of GET /api/users/{id}, which the book's OpenAPI page includes whole. It is
   * pinned byte for byte, laid out by {@link #layout}, so the page shows exactly what is checked.
   */
  private static final String GET_USER = "openapi/get-user-responses.json.golden";

  /** The widest line the layout writes a value on, so the page reads on a phone. */
  private static final int WIDTH = 62;

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @Test
  @DisplayName("Matches the checked-in document")
  void matchesTheCheckedInDocument() throws Exception {
    String body =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    String actual =
        jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(jsonMapper.readTree(body));
    Path written = Path.of("build", GOLDEN);
    Files.createDirectories(written.getParent());
    Files.writeString(written, actual + "\n", StandardCharsets.UTF_8);

    String expected = new ClassPathResource(GOLDEN).getContentAsString(StandardCharsets.UTF_8);
    JSONAssert.assertEquals(
        "The document differs from src/test/resources/" + GOLDEN + "; the new one is " + written,
        expected,
        actual,
        JSONCompareMode.STRICT);
  }

  @Test
  @DisplayName("Gives GET /api/users/{id} the responses the book shows")
  void getUserResponses() throws Exception {
    String body =
        mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString();
    JsonNode responses =
        jsonMapper
            .readTree(body)
            .path("paths")
            .path("/api/users/{id}")
            .path("get")
            .path("responses");
    String actual = layout(responses, 0, 0) + "\n";
    Path written = Path.of("build", GET_USER);
    Files.createDirectories(written.getParent());
    Files.writeString(written, actual, StandardCharsets.UTF_8);

    assertThat(actual)
        .as(
            "The responses differ from src/test/resources/%s; the new ones are %s",
            GET_USER, written)
        .isEqualTo(new ClassPathResource(GET_USER).getContentAsString(StandardCharsets.UTF_8));
  }

  /**
   * Writes a value on one line when it fits in {@link #WIDTH} columns from where it starts, and
   * otherwise one member or element to a line, indented by two.
   */
  private String layout(JsonNode node, int indent, int lead) {
    String compact = compact(node);
    if (!node.isContainer() || compact.length() + lead <= WIDTH) {
      return compact;
    }
    String pad = " ".repeat(indent + 2);
    List<String> lines = new ArrayList<>();
    if (node.isObject()) {
      for (Map.Entry<String, JsonNode> member : node.properties()) {
        String key = jsonMapper.writeValueAsString(member.getKey()) + ": ";
        lines.add(pad + key + layout(member.getValue(), indent + 2, indent + 2 + key.length()));
      }
      return "{\n" + String.join(",\n", lines) + "\n" + " ".repeat(indent) + "}";
    }
    for (JsonNode element : node) {
      lines.add(pad + layout(element, indent + 2, indent + 2));
    }
    return "[\n" + String.join(",\n", lines) + "\n" + " ".repeat(indent) + "]";
  }

  /** Writes a value on one line, with a space after each comma and colon. */
  private String compact(JsonNode node) {
    if (node.isObject()) {
      return node.properties().stream()
          .map(m -> jsonMapper.writeValueAsString(m.getKey()) + ": " + compact(m.getValue()))
          .collect(Collectors.joining(", ", "{", "}"));
    }
    if (node.isArray()) {
      List<String> elements = new ArrayList<>();
      node.forEach(element -> elements.add(compact(element)));
      return elements.stream().collect(Collectors.joining(", ", "[", "]"));
    }
    return node.toString();
  }
}
