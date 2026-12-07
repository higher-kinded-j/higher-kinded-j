// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.Set;
import java.util.TreeSet;
import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Each handler family, success and failure, answered by the real handler: the response it writes
 * must have the shape the document gives for its status. The body's fields must be the documented
 * schema's fields, a body the document leaves out must be absent, and a documented header present.
 */
@SpringBootTest(classes = ShopApplication.class)
@AutoConfigureMockMvc
@DisplayName("The document's bodies agree with the handlers")
class ResponseShapeParityTest {

  private static final String ITEM = "{\"id\":\"w1\",\"name\":\"Widget\"}";
  private static final String BLANK = "{\"id\":\"w1\",\"name\":\"\"}";

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @ParameterizedTest(name = "{0} {1} -> {3}")
  @CsvSource(
      delimiter = '|',
      value = {
        "get    | /shop/items/found         | /shop/items/{kind} | 200 | -",
        "get    | /shop/items/missing       | /shop/items/{kind} | 404 | -",
        "post   | /shop/items               | /shop/items        | 201 | item",
        "delete | /shop/items/w1            | /shop/items/{id}   | 204 | -",
        "put    | /shop/items/w1            | /shop/items/{id}   | 200 | -",
        "get    | /shop/warned?both=true    | /shop/warned       | 200 | -",
        "post   | /shop/parse               | /shop/parse        | 422 | blank",
        "post   | /shop/check               | /shop/check        | 400 | blank",
        "get    | /shop/maybe?found=false   | /shop/maybe        | 404 | -",
        "get    | /shop/try?fail=true       | /shop/try          | 500 | -",
        "get    | /shop/io?fail=true        | /shop/io           | 500 | -",
        "get    | /shop/problems            | /shop/problems     | 422 | -",
        "post   | /signup                   | /signup            | 422 | blank",
        "get    | /signup/page?size=0       | /signup/page       | 422 | -",
        "get    | /signup/tagged?tags=x     | /signup/tagged     | 422 | -"
      })
  @DisplayName("The handler writes the body and headers the document gives for the status")
  void documentedShape(String method, String uri, String path, int status, String body)
      throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);
    var call = request(HttpMethod.valueOf(method.toUpperCase()), uri);
    if (!body.equals("-")) {
      call.contentType(MediaType.APPLICATION_JSON).content(body.equals("item") ? ITEM : BLANK);
    }
    MockHttpServletResponse response = mockMvc.perform(call).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(status);
    JsonNode documented = doc.response(method, path, String.valueOf(status));
    JsonNode schema = documented.path("content").path("application/json").path("schema");
    if (schema.isMissingNode()) {
      assertThat(response.getContentAsString()).isEmpty();
    } else {
      JsonNode written = jsonMapper.readTree(response.getContentAsString());
      assertThat(fields(written)).isEqualTo(documentedFields(doc, schema));
      if (written.has("error")) {
        // One level down: the error is the kind of JSON the document says it is
        assertThat(kindsOf(doc, schema.path("properties").path("error")))
            .as("the documented error of %s %s", method, uri)
            .contains(kindOf(written.path("error")));
      }
      JsonNode errors = written.path("errors");
      if (errors.isArray() && errors.get(0).isObject()) {
        // The 422 leg: each written error has the fields of the documented item
        assertThat(fields(errors.get(0)))
            .isEqualTo(fields(doc.component("HkjFieldErrorItem").path("properties")));
      }
    }
    for (String header : documented.path("headers").propertyNames()) {
      assertThat(response.getHeader(header)).as(header).isNotNull();
    }
  }

  /** The fields a schema documents, following a reference, or the alternatives of an anyOf. */
  private static Set<String> documentedFields(ShopDocument doc, JsonNode schema) {
    if (schema.has("$ref")) {
      String name = schema.path("$ref").asString().substring("#/components/schemas/".length());
      return documentedFields(doc, doc.component(name));
    }
    if (schema.has("anyOf")) {
      // The alternatives the handler may write, compared as the union of their fields
      Set<String> any = new TreeSet<>();
      schema.path("anyOf").forEach(alternative -> any.addAll(documentedFields(doc, alternative)));
      return any;
    }
    return fields(schema.path("properties"));
  }

  /** The JSON kinds a schema allows: array, object or string, following references. */
  private static Set<String> kindsOf(ShopDocument doc, JsonNode schema) {
    if (schema.has("$ref")) {
      String name = schema.path("$ref").asString().substring("#/components/schemas/".length());
      return kindsOf(doc, doc.component(name));
    }
    Set<String> kinds = new TreeSet<>();
    for (String alternatives : new String[] {"anyOf", "oneOf"}) {
      schema.path(alternatives).forEach(alternative -> kinds.addAll(kindsOf(doc, alternative)));
    }
    if (schema.has("type")) {
      JsonNode type = schema.path("type");
      if (type.isArray()) {
        type.forEach(each -> kinds.add(each.asString()));
      } else {
        kinds.add(type.asString());
      }
    } else if (schema.has("properties") || schema.has("allOf")) {
      kinds.add("object");
    }
    return kinds;
  }

  private static String kindOf(JsonNode node) {
    return node.isArray()
        ? "array"
        : node.isObject() ? "object" : node.isString() ? "string" : "other";
  }

  private static Set<String> fields(JsonNode object) {
    return new TreeSet<>(object.propertyNames());
  }
}
