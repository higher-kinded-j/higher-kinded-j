// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.ArrayList;
import java.util.List;
import org.higherkindedj.spring.autoconfigure.HkjProperties;
import org.higherkindedj.spring.openapi.HkjOperationCustomizer.HandlerAnswers;
import org.higherkindedj.spring.openapi.app.ShopApplication;
import org.higherkindedj.spring.openapi.app.ShopController;
import org.higherkindedj.spring.web.returnvalue.DefaultErrorStatusCodeStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(classes = ShopApplication.class)
@AutoConfigureMockMvc
@DisplayName("HkjOperationCustomizer")
class HkjOperationCustomizerTest {

  private static final String ITEMS = "/shop/items/{kind}";
  private static final String ENVELOPE_ERROR = "error";
  private static final HandlerAnswers BODIES = new HandlerAnswers(_ -> true, _ -> false);

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;
  @Autowired private HkjProperties properties;

  private ShopDocument doc;

  @BeforeEach
  void fetch() throws Exception {
    doc = ShopDocument.fetch(mockMvc, jsonMapper);
  }

  private static String ref(String schema) {
    return "#/components/schemas/" + schema;
  }

  private static List<String> refs(JsonNode oneOf) {
    List<String> refs = new ArrayList<>();
    oneOf.forEach(alternative -> refs.add(alternative.path("$ref").asString()));
    return refs;
  }

  @Nested
  @DisplayName("Either")
  class EitherResponses {

    @Test
    @DisplayName("Writes the success value and one response per status a Left can have")
    void oneResponsePerStatus() {
      assertThat(doc.codes("get", ITEMS))
          .containsExactlyInAnyOrder("200", "402", "404", "409", "410", "423", "500", "default");
      assertThat(doc.json("get", ITEMS, "200").path("$ref").asString()).isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("Wraps each error in the envelope the handler writes, naming its type")
    void envelopeNamesTheType() {
      JsonNode notFound = doc.json("get", ITEMS, "404");

      assertThat(notFound.path("properties").path("success").path("enum").get(0).asBoolean())
          .isFalse();
      assertThat(notFound.path("properties").path(ENVELOPE_ERROR).path("$ref").asString())
          .isEqualTo(ref("ItemNotFound"));
      assertThat(notFound.path("required").toString()).contains("success", ENVELOPE_ERROR);
      assertThat(doc.response("get", ITEMS, "404").path("description").asString())
          .isEqualTo("ItemNotFound");
    }

    @Test
    @DisplayName("Reads @ErrorStatus, the mapping table and a forType resolver")
    void readsEveryRule() {
      assertThat(doc.response("get", ITEMS, "409").path("description").asString())
          .isEqualTo("AlreadyReserved or OutOfStock");
      assertThat(doc.response("get", ITEMS, "410").path("description").asString())
          .isEqualTo("Discontinued");
      assertThat(doc.response("get", ITEMS, "402").path("description").asString())
          .isEqualTo("PaymentDeclined");
      assertThat(doc.response("get", ITEMS, "423").path("description").asString())
          .isEqualTo("Locked");
    }

    @Test
    @DisplayName("Puts a status chosen by the value under default, and names header carriers")
    void byValueUnderDefault() {
      JsonNode byValue = doc.response("get", ITEMS, "default");

      assertThat(byValue.path("description").asString())
          .isEqualTo(
              "Status chosen per error: Rejected or Throttled. Throttled may set response headers");
      assertThat(byValue.path(HkjOperationCustomizer.CHOSEN_BY).toString())
          .contains("Rejected: HttpStatusCarrier.httpStatus()")
          .contains("Throttled: an ErrorStatusResolver for Throttled");
      assertThat(
              refs(
                  doc.json("get", ITEMS, "default").path("properties").path("error").path("anyOf")))
          .containsExactly(ref("Rejected"), ref("Throttled"));
    }

    @Test
    @DisplayName("Joins its response to one an exception handler declares at the same status")
    void joinsTheAdvice() {
      JsonNode failed = doc.response("get", ITEMS, "500");

      assertThat(failed.path("description").asString()).endsWith("; Unexplained");
      assertThat(failed.path("content").propertyNames()).contains("*/*", "application/json");
      assertThat(
              doc.json("get", ITEMS, "500")
                  .path("properties")
                  .path(ENVELOPE_ERROR)
                  .path("$ref")
                  .asString())
          .isEqualTo(ref("Unexplained"));
    }

    @Test
    @DisplayName("Honours @ResponseStatus on the success response")
    void responseStatus() {
      assertThat(doc.codes("post", "/shop/items")).contains("201").doesNotContain("200");
      assertThat(doc.json("post", "/shop/items", "201").path("$ref").asString())
          .isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("Writes no body for Unit, or for a status that carries none")
    void noBody() {
      assertThat(doc.response("delete", "/shop/items/{id}", "204").has("content")).isFalse();
      assertThat(doc.response("put", "/shop/items/{id}", "200").has("content")).isFalse();
    }

    @Test
    @DisplayName("A collection Left takes the status its elements agree on, or the strategy's")
    void collectionLeft() {
      String batches = "/shop/batches/{kind}";

      assertThat(doc.codes("get", batches))
          .containsExactlyInAnyOrder("200", "409", "410", "500", "default");
      JsonNode error = doc.json("get", batches, "410").path("properties").path(ENVELOPE_ERROR);
      assertThat(error.path("type").asString()).isEqualTo("array");
      assertThat(error.path("minItems").asInt()).isEqualTo(1);
      assertThat(doc.response("get", batches, "410").path("description").asString())
          .isEqualTo("A list of Discontinued");
      assertThat(doc.response("get", batches, "409").path("description").asString())
          .isEqualTo("A list of AlreadyReserved or OutOfStock");
      assertThat(doc.response("get", batches, "500").path("description").asString())
          .endsWith("; A list of ShopError. Throttled may set response headers");
      assertThat(doc.response("get", batches, "default").path("description").asString())
          .isEqualTo("Status chosen per error: a list of Rejected");
    }
  }

  @Nested
  @DisplayName("Unusual Lefts")
  class UnusualLefts {

    @Test
    @DisplayName("An error at the success status joins the success response")
    void errorAtTheSuccessStatus() {
      JsonNode accepted = doc.response("post", "/shop/queue", "202");

      // 500 is the exception handler's, which springdoc adds to every operation
      assertThat(doc.codes("post", "/shop/queue")).containsExactlyInAnyOrder("202", "500");
      assertThat(accepted.path("description").asString()).isEqualTo("Accepted; Pending");
      assertThat(doc.json("post", "/shop/queue", "202").path("anyOf")).hasSize(2);
    }

    @Test
    @DisplayName("An array Left takes the status its elements agree on")
    void arrayLeft() {
      assertThat(doc.codes("get", "/shop/reserve")).containsExactlyInAnyOrder("200", "409", "500");
      assertThat(doc.response("get", "/shop/reserve", "500").path("description").asString())
          .doesNotContain("OutOfStock");
      assertThat(doc.response("get", "/shop/reserve", "409").path("description").asString())
          .isEqualTo("A list of OutOfStock");
    }

    @Test
    @DisplayName("A collection that declares its own status takes it")
    void collectionWithItsOwnStatus() {
      assertThat(doc.codes("get", "/shop/problems")).containsExactlyInAnyOrder("200", "422", "500");
      assertThat(doc.response("get", "/shop/problems", "422").path("description").asString())
          .isEqualTo("A list of String");
      assertThat(
              doc.json("get", "/shop/problems", "422")
                  .path("properties")
                  .path(ENVELOPE_ERROR)
                  .path("type")
                  .asString())
          .isEqualTo("array");
    }

    @Test
    @DisplayName("A type that can be extended goes under default, since a subclass may override")
    void openType() {
      assertThat(doc.codes("get", "/shop/open/{kind}"))
          .contains("default")
          .doesNotContain("400", "409");
      assertThat(doc.response("get", "/shop/open/{kind}", "default").path("description").asString())
          .isEqualTo("Status chosen per error: OpenFailure");
    }

    @Test
    @DisplayName("Describes an error generic in an F-bounded type without looping")
    void fBoundedError() {
      assertThat(doc.codes("get", "/shop/range")).contains("200", "416");
      assertThat(doc.response("get", "/shop/range", "416").path("description").asString())
          .isEqualTo("OutOfRange");
    }

    @Test
    @DisplayName("Reads a generic error's variant with the type arguments it is declared with")
    void genericVariant() {
      JsonNode single =
          doc.json("get", "/shop/refusal", "422").path("properties").path(ENVELOPE_ERROR);
      JsonNode inList =
          doc.json("get", "/shop/refusals", "422")
              .path("properties")
              .path(ENVELOPE_ERROR)
              .path("items");

      for (JsonNode refused : List.of(single, inList)) {
        String name = refused.path("$ref").asString().substring(ref("").length());
        assertThat(doc.component(name).path("properties").path("detail").path("type").asString())
            .as(name)
            .isEqualTo("string");
      }
    }

    @Test
    @DisplayName("Lists a collection's sealed elements with anyOf")
    void collectionItemsAnyOf() {
      JsonNode items =
          doc.json("get", "/shop/batches/{kind}", "410")
              .path("properties")
              .path(ENVELOPE_ERROR)
              .path("items");

      assertThat(items.has("anyOf")).isTrue();
      assertThat(items.has("oneOf")).isFalse();
    }

    @Test
    @DisplayName("Resolves a generic base controller's type argument")
    void genericController() {
      assertThat(doc.json("get", "/shop/generic/{id}", "200").path("$ref").asString())
          .isEqualTo(ref("Item"));
      assertThat(doc.codes("get", "/shop/generic/{id}")).contains("404");
    }

    @Test
    @DisplayName("One FieldError takes the 422 leg, and one message the invalid status")
    void singleInvalid() {
      assertThat(doc.codes("post", "/shop/parse-one")).contains("422").doesNotContain("400");
      assertThat(doc.codes("post", "/shop/check-one")).contains("400").doesNotContain("422");
      assertThat(
              doc.json("post", "/shop/check-one", "400")
                  .path("properties")
                  .path("errors")
                  .path("type")
                  .asString())
          .isEqualTo("string");
    }

    @Test
    @DisplayName("An array of FieldErrors takes the 422 leg")
    void fieldErrorArray() {
      assertThat(doc.codes("post", "/shop/parse-array")).contains("422").doesNotContain("400");
    }
  }

  @Nested
  @DisplayName("EitherOrBoth and Validated")
  class AccumulatingResponses {

    @Test
    @DisplayName("Adds the warnings header to an EitherOrBoth success")
    void warningsHeader() {
      JsonNode success = doc.response("get", "/shop/warned", "200");

      assertThat(success.path("headers").has("X-Hkj-Warnings")).isTrue();
      assertThat(doc.json("get", "/shop/warned", "200").path("$ref").asString())
          .isEqualTo(ref("Item"));
      assertThat(doc.codes("get", "/shop/warned")).contains("500");
    }

    @Test
    @DisplayName("Gives an Invalid of FieldErrors the 422 leg's body")
    void fieldErrorLeg() {
      JsonNode body = doc.json("post", "/shop/parse", "422");

      assertThat(body.path("properties").path("valid").path("enum").get(0).asBoolean()).isFalse();
      assertThat(body.path("properties").path("errors").path("items").path("$ref").asString())
          .isEqualTo(ref(HkjOperationCustomizer.FIELD_ERROR_SCHEMA));
      assertThat(body.path("properties").path("errorCount").path("type").asString())
          .isEqualTo("integer");
      assertThat(
              doc.component(HkjOperationCustomizer.FIELD_ERROR_SCHEMA)
                  .path("properties")
                  .propertyNames())
          .containsExactly("path", "segments", "message");
    }

    @Test
    @DisplayName("Gives any other Invalid its errors at the invalid status")
    void genericInvalid() {
      JsonNode errors = doc.json("post", "/shop/check", "400").path("properties").path("errors");

      assertThat(doc.codes("post", "/shop/check")).contains("200", "400").doesNotContain("422");
      assertThat(errors.path("type").asString()).isEqualTo("array");
      assertThat(errors.path("items").path("type").asString()).isEqualTo("string");
    }
  }

  @Nested
  @DisplayName("Paths that run an effect")
  class EffectResponses {

    @Test
    @DisplayName("MaybePath has its Nothing response")
    void maybe() {
      assertThat(doc.codes("get", "/shop/maybe")).contains("200", "404");
      assertThat(
              doc.json("get", "/shop/maybe", "404")
                  .path("properties")
                  .path(ENVELOPE_ERROR)
                  .path("type")
                  .asString())
          .isEqualTo("string");
    }

    @Test
    @DisplayName(
        "Each effect path has its configured failure status, and the timeout where it waits")
    void failures() {
      assertThat(doc.codes("get", "/shop/try")).contains("200", "500").doesNotContain("504");
      assertThat(doc.codes("get", "/shop/io")).contains("200", "500").doesNotContain("504");
      assertThat(doc.codes("get", "/shop/free")).contains("200", "500").doesNotContain("504");
      assertThat(doc.codes("get", "/shop/future")).contains("200", "500", "504");
      assertThat(doc.codes("get", "/shop/vtask")).contains("200", "500", "504");
      assertThat(doc.json("get", "/shop/future", "200").path("$ref").asString())
          .isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("A VStreamPath is an event stream of its elements")
    void stream() {
      assertThat(
              doc.schema("get", "/shop/stream", "200", "text/event-stream").path("$ref").asString())
          .isEqualTo(ref("Item"));
      assertThat(doc.codes("get", "/shop/stream")).contains("500", "504");
    }

    @Test
    @DisplayName("A VStreamPath of ServerSentEvent is an event stream of the events' data")
    void eventStream() {
      assertThat(
              doc.schema("get", "/shop/events", "200", "text/event-stream").path("$ref").asString())
          .isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("A VStreamPath of Unit still streams an event for each element")
    void unitStream() {
      assertThat(doc.response("get", "/shop/ticks", "200").path("content").has("text/event-stream"))
          .isTrue();
    }

    @Test
    @DisplayName("Describes exception details when the handler includes them")
    void exceptionDetails() {
      JsonNode details = doc.json("get", "/shop/io", "500").path("properties").path(ENVELOPE_ERROR);
      JsonNode message =
          doc.json("get", "/shop/try", "500").path("properties").path(ENVELOPE_ERROR);

      assertThat(details.path("properties").propertyNames()).containsExactly("type", "message");
      assertThat(message.path("type").asString()).isEqualTo("string");
    }
  }

  @Nested
  @DisplayName("Responses written by hand")
  class ByHand {

    @Test
    @DisplayName("Keep their description and gain the body the handler writes")
    void descriptionKeptBodyFilled() {
      JsonNode notFound = doc.response("get", "/shop/explicit", "404");

      assertThat(notFound.path("description").asString()).isEqualTo("No such item");
      assertThat(
              doc.json("get", "/shop/explicit", "404")
                  .path("properties")
                  .path(ENVELOPE_ERROR)
                  .path("$ref")
                  .asString())
          .isEqualTo(ref("ItemNotFound"));
    }

    @Test
    @DisplayName("Keep a body they give")
    void bodyKept() {
      assertThat(doc.response("get", "/shop/explicit", "409").path("description").asString())
          .isEqualTo("Written by hand");
      assertThat(doc.json("get", "/shop/explicit", "409").path("type").asString())
          .isEqualTo("string");
    }

    @Test
    @DisplayName("A status the handler never writes is given one of its failure bodies")
    void undeclaredStatus() {
      JsonNode stale = doc.json("get", "/shop/explicit", "400");

      assertThat(stale.path("anyOf").isArray()).isTrue();
      assertThat(stale.toString()).contains("\"success\"").doesNotContain("isRight");
    }

    @Test
    @DisplayName("A success status written by hand keeps its description and gains the value")
    void successByHand() {
      assertThat(doc.response("get", "/shop/explicit", "200").path("description").asString())
          .isEqualTo("The item");
      assertThat(doc.json("get", "/shop/explicit", "200").path("$ref").asString())
          .isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("A status the handler never writes, and that is no error, is given no body")
    void undeclaredRedirect() {
      assertThat(doc.response("get", "/shop/explicit", "302").path("description").asString())
          .isEqualTo("Moved elsewhere");
      assertThat(doc.response("get", "/shop/explicit", "302").has("content")).isFalse();
    }

    @Test
    @DisplayName("A status written by hand that carries no body is given none")
    void bodilessByHand() {
      assertThat(doc.response("get", "/shop/explicit", "204").path("description").asString())
          .isEqualTo("Nothing to send");
      assertThat(doc.response("get", "/shop/explicit", "204").has("content")).isFalse();
    }

    @Test
    @DisplayName("Are read from @Operation and from a single @ApiResponse too")
    void otherDeclarations() {
      assertThat(doc.response("get", "/shop/declared", "404").path("description").asString())
          .isEqualTo("Gone missing");
      assertThat(
              doc.json("get", "/shop/declared", "404")
                  .path("properties")
                  .path(ENVELOPE_ERROR)
                  .path("$ref")
                  .asString())
          .isEqualTo(ref("ItemNotFound"));
      assertThat(doc.json("get", "/shop/declared", "503").path("anyOf").isArray()).isTrue();
    }

    @Test
    @DisplayName("Sit beside the statuses the handler derives")
    void derivedStillThere() {
      assertThat(doc.codes("get", "/shop/explicit"))
          .contains("200", "402", "410", "423", "default");
    }
  }

  @Nested
  @DisplayName("A parameter Spring validates")
  class ValidatedParameters {

    private static final String LOCATED =
        "Validation failed; each error names the path of its field";

    @Test
    @DisplayName("Adds the 422 the bridge writes for a failed @Valid body, as a located Invalid")
    void validBody() {
      JsonNode failed = doc.json("post", "/signup", "422");

      assertThat(doc.response("post", "/signup", "422").path("description").asString())
          .isEqualTo(LOCATED);
      assertThat(failed.path("properties").propertyNames())
          .containsExactly("valid", "errors", "errorCount");
      assertThat(failed.path("properties").path("errors").path("items").path("$ref").asString())
          .isEqualTo(ref(HkjOperationCustomizer.FIELD_ERROR_SCHEMA));
      assertThat(doc.codes("post", "/signup")).contains("200", "404");
    }

    @Test
    @DisplayName("Adds it to a return type no handler here writes, keeping springdoc's responses")
    void plainReturnType() {
      assertThat(doc.codes("get", "/signup/page")).contains("200", "422");
      assertThat(doc.schema("get", "/signup/page", "200", "*/*").path("$ref").asString())
          .isEqualTo(ref("Item"));
    }

    @Test
    @DisplayName("Reads a constraint or @Valid on a container's elements")
    void elementConstraint() {
      assertThat(doc.codes("get", "/signup/tagged")).contains("422");
      assertThat(doc.codes("post", "/signup/batch")).contains("422");
    }

    @Test
    @DisplayName("Adds none for a parameter no one validates, or one a BindingResult keeps")
    void notRejected() {
      assertThat(doc.codes("get", "/signup/unchecked")).doesNotContain("422");
      assertThat(doc.codes("post", "/signup/held")).doesNotContain("422");
    }

    @Test
    @DisplayName("Joins a Validated's own 422 leg, which is the same response")
    void sameLeg() {
      assertThat(doc.response("post", "/signup/parsed", "422").path("description").asString())
          .isEqualTo(LOCATED);
      assertThat(doc.json("post", "/signup/parsed", "422").has("anyOf")).isFalse();
    }

    @Test
    @DisplayName("Joins an error the Left places at the same status")
    void sharedStatus() {
      assertThat(doc.response("post", "/signup/refused", "422").path("description").asString())
          .contains("Refused", LOCATED);
      assertThat(doc.json("post", "/signup/refused", "422").path("anyOf")).hasSize(2);
    }

    @Test
    @DisplayName("Keeps the description of a 422 written by hand, and gives it the body")
    void byHand() {
      assertThat(doc.response("post", "/signup/explained", "422").path("description").asString())
          .isEqualTo("Check the form");
      assertThat(doc.json("post", "/signup/explained", "422").path("properties").has("errors"))
          .isTrue();
      // A return type no handler here writes keeps springdoc's responses, and gains only the 422
      assertThat(doc.response("post", "/signup/explained", "404").path("content").has("*/*"))
          .isTrue();
      assertThat(doc.codes("post", "/signup/explained"))
          .containsExactlyInAnyOrder("404", "422", "500");
    }

    @Test
    @DisplayName("Joins springdoc's success at the same status, keeping both bodies")
    void sharedWithSuccess() {
      assertThat(doc.response("post", "/signup/pending", "422").path("content").propertyNames())
          .containsExactlyInAnyOrder("*/*", "application/json");
    }

    @Test
    @DisplayName("Adds none where an @ExceptionHandler takes the failure first")
    void ownExceptionHandler() {
      assertThat(doc.codes("post", "/guarded")).contains("400", "404").doesNotContain("422");
    }
  }

  @Nested
  @DisplayName("A method that renders a view")
  class Views {

    @Test
    @DisplayName("Is left to springdoc, with no response the handlers would write as JSON")
    void leftToSpringdoc() {
      assertThat(doc.codes("post", "/pages/signup")).doesNotContain("404", "422", "default");
      assertThat(
              doc.response("post", "/pages/signup", "200").path("content").has("application/json"))
          .isFalse();
    }
  }

  @Nested
  @DisplayName("The document")
  class TheDocument {

    @Test
    @DisplayName("Leaves an operation alone when springdoc calls the overload without components")
    void overloadWithoutComponents() throws Exception {
      HkjOperationCustomizer customizer =
          new HkjOperationCustomizer(
              new HkjProperties(),
              new DefaultErrorStatusCodeStrategy(null),
              List.of(),
              SpecVersion.V31,
              BODIES);
      Operation operation = new Operation();

      assertThat(
              customizer.customize(
                  operation,
                  new HandlerMethod(
                      new ShopController(),
                      ShopController.class.getMethod("maybe", boolean.class))))
          .isSameAs(operation);
      assertThat(operation.getResponses()).isNull();
    }

    @Test
    @DisplayName("Builds each body afresh, so no two responses share a schema object")
    void noSharedSchemas() throws Exception {
      // The shop's own properties, which write an unplaced error at 500, so 400 is never derived
      HkjOperationCustomizer customizer =
          new HkjOperationCustomizer(
              properties,
              new DefaultErrorStatusCodeStrategy(null),
              List.of(),
              SpecVersion.V31,
              BODIES);
      Operation operation = new Operation();
      ApiResponses responses = new ApiResponses();
      for (String code : List.of("200", "404", "400", "302")) {
        responses.addApiResponse(code, new ApiResponse().description("by hand " + code));
      }
      responses.addApiResponse("203", new ApiResponse().description("from a cache"));
      operation.setResponses(responses);

      customizer.customize(
          operation,
          new Components(),
          new HandlerMethod(new ShopController(), ShopController.class.getMethod("explicit")));

      ApiResponses written = operation.getResponses();
      Schema<?> success = schemaOf(written.get("200"));
      assertThat(schemaOf(written.get("203"))).isEqualTo(success).isNotSameAs(success);
      Schema<?> stale = schemaOf(written.get("400"));
      Schema<?> notFound = schemaOf(written.get("404"));
      assertThat(stale.getAnyOf()).noneMatch(alternative -> alternative == notFound);
    }

    private static Schema<?> schemaOf(ApiResponse response) {
      return response.getContent().get("application/json").getSchema();
    }

    @Test
    @DisplayName("Refuses a missing answer about the handlers")
    void handlerAnswersNotNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> new HandlerAnswers(null, _ -> true))
          .withMessageContaining("writesBody");
      assertThatNullPointerException()
          .isThrownBy(() -> new HandlerAnswers(_ -> true, null))
          .withMessageContaining("validationBridge");
    }

    @Test
    @DisplayName("Holds no schema for the declared return types the handlers never write")
    void noBeanSchemasForReturnTypes() {
      assertThat(doc.components())
          .noneMatch(name -> name.startsWith("Either"))
          .noneMatch(name -> name.endsWith("Path") || name.contains("PathItem"))
          .doesNotContain(
              "Left", "Right", "Valid", "Invalid", "ValidatedNonEmptyListFieldErrorItem");
    }

    @Test
    @DisplayName("Writes every handled response as JSON, as the handlers do")
    void jsonMediaType() {
      assertThat(doc.response("get", ITEMS, "200").path("content").propertyNames())
          .containsExactly("application/json");
    }
  }
}
