// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.List;
import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * The document is only worth reading if it says what the handlers do. Each request below is
 * answered by the real handler, which must write the expected status. A client reads the response
 * the document lists for that status, and {@code default} only when it lists none; that response
 * must name the error.
 */
@SpringBootTest(classes = ShopApplication.class)
@AutoConfigureMockMvc
@DisplayName("The document agrees with the handlers")
class DocumentParityTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @ParameterizedTest(name = "{0} {1} -> {2}, read as {3}")
  @CsvSource({
    "/shop/items/{kind}, found, 200, 200, OK",
    "/shop/items/{kind}, missing, 404, 404, ItemNotFound",
    "/shop/items/{kind}, out-of-stock, 409, 409, OutOfStock",
    "/shop/items/{kind}, reserved, 409, 409, AlreadyReserved",
    "/shop/items/{kind}, discontinued, 410, 410, Discontinued",
    "/shop/items/{kind}, declined, 402, 402, PaymentDeclined",
    "/shop/items/{kind}, locked, 423, 423, Locked",
    "/shop/items/{kind}, unexplained, 500, 500, Unexplained",
    "/shop/items/{kind}, throttled, 429, default, Throttled",
    "/shop/items/{kind}, throttled-long, 503, default, Throttled",
    "/shop/items/{kind}, rejected, 418, default, Rejected",
    "/shop/batches/{kind}, discontinued, 410, 410, Discontinued",
    "/shop/batches/{kind}, mixed, 500, 500, ShopError",
    "/shop/open/{kind}, base, 400, default, OpenFailure",
    "/shop/open/{kind}, conflict, 409, default, OpenFailure"
  })
  @DisplayName(
      "The handler writes the status, and the response a client reads for it names the error")
  void documentedStatus(String path, String kind, int status, String readAs, String named)
      throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);
    int written = mockMvc.perform(get(path, kind)).andReturn().getResponse().getStatus();
    String code = String.valueOf(written);

    assertThat(written).isEqualTo(status);
    String read = doc.codes("get", path).contains(code) ? code : "default";
    assertThat(read).isEqualTo(readAs);
    assertThat(doc.response("get", path, read).path("description").asString()).contains(named);
  }

  @ParameterizedTest(name = "{0} {1} -> {2}")
  @CsvSource(
      delimiter = '|',
      value = {
        "post | /signup               | 422",
        "post | /signup/parsed        | 422",
        "post | /signup/refused       | 422",
        "post | /signup/explained     | 422",
        "get  | /signup/page?size=0   | 422",
        "get  | /signup/tagged?tags=x | 422",
        "post | /signup/batch         | 422",
        "get  | /checked/page?size=0  | 422",
        "post | /signup/held          | 200",
        "post | /guarded              | 400"
      })
  @DisplayName(
      "A request that fails validation is written with a status the document lists, and 422 only"
          + " where the bridge writes it")
  void failedValidation(String method, String uri, int status) throws Exception {
    ShopDocument doc = ShopDocument.fetch(mockMvc, jsonMapper);
    var call = request(HttpMethod.valueOf(method.toUpperCase()), uri);
    if (method.equals("post")) {
      String blank = "{\"id\":\"w1\",\"name\":\"\"}";
      call.contentType(MediaType.APPLICATION_JSON)
          .content(uri.endsWith("/batch") ? "[" + blank + "]" : blank);
    }
    int written = mockMvc.perform(call).andReturn().getResponse().getStatus();
    List<String> codes = doc.codes(method, uri.split("\\?")[0]);

    assertThat(written).isEqualTo(status);
    assertThat(codes).contains(String.valueOf(status));
    if (status != 422) {
      assertThat(codes).doesNotContain("422");
    }
  }
}
