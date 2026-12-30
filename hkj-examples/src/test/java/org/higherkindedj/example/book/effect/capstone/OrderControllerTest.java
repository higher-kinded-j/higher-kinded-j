// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.capstone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.PAID;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.PLACED;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.SHIPPED;
import static org.higherkindedj.example.book.effect.capstone.PlacingAnOrderBook.UNKNOWN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.higherkindedj.example.book.effect.GatewayDeclined;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubNotifier;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Holds what the capstone's endpoint answers: a status and a body for each of the outcomes. */
// The cached slice would otherwise keep the JVM-wide MDC registration open for
// RequestContextBookTest.
@WebMvcTest(controllers = OrderController.class, properties = "hkj.propagation.mdc=false")
@TestPropertySource("classpath:effect-capstone-statuses.properties")
@DisplayName("Placing an order over HTTP: a status and a body for each outcome")
class OrderControllerTest {

  private static final String GOOD =
      """
      {"name":"Ada","email":"ada@example.com",
       "lines":[{"sku":"LAMP","quantity":1}]}""";

  private static final String BAD =
      """
      {"name":" ","email":"ada.example.com",
       "lines":[{"sku":"LAMP","quantity":1},{"sku":"DESK","quantity":0}]}""";

  /** The orders and the gateway behind the endpoint, each of which a test may put back or swap. */
  static final class Backstage implements JpaOrders, PaymentGateway {
    private volatile JpaOrders orders = PlacingAnOrderBook.orders();
    private volatile PaymentGateway gateway = StubGateway.accepting();

    void reset() {
      orders = PlacingAnOrderBook.orders();
      gateway = StubGateway.accepting();
    }

    void declining(String code) {
      gateway = StubGateway.declining(code);
    }

    void failing(RuntimeException fault) {
      gateway =
          (order, amount) -> {
            throw fault;
          };
    }

    @Override
    public Optional<Order> findById(UUID id) {
      return orders.findById(id);
    }

    @Override
    public Order save(Order order) {
      return orders.save(order);
    }

    @Override
    public Either<GatewayDeclined, PaymentReceipt> charge(Order order, BigDecimal amount) {
      return gateway.charge(order, amount);
    }
  }

  @SpringBootConfiguration
  @Import(OrderController.class)
  static class App {

    @Bean
    Backstage backstage() {
      return new Backstage();
    }

    @Bean
    CircuitBreaker breaker() {
      return CircuitBreaker.withDefaults();
    }

    @Bean
    OrderService orderService(Backstage backstage, CircuitBreaker breaker) {
      return new OrderService(
          backstage,
          StubRates.live(),
          StubCourier.quoting(),
          backstage,
          StubNotifier.sending(),
          breaker,
          Duration.ofSeconds(5));
    }
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private Backstage backstage;
  @Autowired private CircuitBreaker breaker;

  @BeforeEach
  void startAfresh() {
    backstage.reset();
    breaker.reset();
  }

  private MvcResult place(UUID id, String body) throws Exception {
    return mockMvc
        .perform(
            post("/orders/{id}/placement", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andReturn();
  }

  @Test
  @DisplayName("a placed order is answered 200 with the order as placed")
  void aPlacedOrderIs200() throws Exception {
    mockMvc
        .perform(
            post("/orders/{id}/placement", PLACED)
                .contentType(MediaType.APPLICATION_JSON)
                .content(GOOD))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.customer").value("Ada"))
        .andExpect(jsonPath("$.reference").value("ch_00000000"));
  }

  @Test
  @DisplayName("a refused request is answered 422")
  void aRefusedRequestIs422() throws Exception {
    assertThat(place(PLACED, BAD).getResponse().getStatus()).isEqualTo(422);
  }

  @Test
  @DisplayName("a body that leaves fields out is answered 422, with a fault for each of them")
  void aBodyWithFieldsLeftOutIs422() throws Exception {
    MvcResult empty = place(PLACED, "{}");
    MvcResult emptyLines =
        place(
            PLACED,
            """
            {"name":"Ada","email":"ada@example.com","lines":[null,{"quantity":1}]}""");

    assertThat(empty.getResponse().getStatus()).isEqualTo(422);
    assertThat(faultsIn(empty)).isEqualTo(3);
    assertThat(emptyLines.getResponse().getStatus()).isEqualTo(422);
    assertThat(faultsIn(emptyLines)).isEqualTo(2);
  }

  private static int faultsIn(MvcResult result) throws Exception {
    return JsonMapper.shared()
        .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
        .get("error")
        .get("faults")
        .size();
  }

  @Test
  @DisplayName("an unknown order is answered 404, from the name of its error alone")
  void anUnknownOrderIs404() throws Exception {
    assertThat(place(UNKNOWN, GOOD).getResponse().getStatus()).isEqualTo(404);
  }

  @Test
  @DisplayName("a shipped order is answered 409")
  void aShippedOrderIs409() throws Exception {
    assertThat(place(SHIPPED, GOOD).getResponse().getStatus()).isEqualTo(409);
  }

  @Test
  @DisplayName("a paid order is answered 409")
  void aPaidOrderIs409() throws Exception {
    assertThat(place(PAID, GOOD).getResponse().getStatus()).isEqualTo(409);
  }

  // ANCHOR: declined
  @Test
  @DisplayName("a declined card is answered 402")
  void aDeclinedCardIs402() throws Exception {
    backstage.declining("insufficient_funds");

    assertThat(place(PLACED, GOOD).getResponse().getStatus()).isEqualTo(402);
  }

  // ANCHOR_END: declined

  @Test
  @DisplayName("an open circuit is answered 503")
  void anOpenCircuitIs503() throws Exception {
    breaker.tripOpen();

    assertThat(place(PLACED, GOOD).getResponse().getStatus()).isEqualTo(503);
  }

  @Test
  @DisplayName(
      "a gateway that throws is not answered as a refusal: the exception leaves the controller")
  void aGatewayThatThrowsLeavesAsAnException() {
    backstage.failing(new IllegalStateException("gateway down"));

    assertThatThrownBy(() -> place(PLACED, GOOD)).hasRootCauseMessage("gateway down");
  }

  @Test
  @DisplayName("three requests, the third a repeat, are answered as the page's transcript shows")
  void answersTheTranscriptThePageShows() throws Exception {
    String transcript =
        exchange(PLACED, BAD) + "\n" + exchange(PLACED, GOOD) + "\n" + exchange(PLACED, GOOD);

    assertThat(transcript)
        .as(
            "the transcript the capstone page includes; if the change is intended, replace"
                + " hkj-examples/src/test/resources/golden/effect-capstone-http.golden"
                + " with:%n%s",
            transcript)
        .isEqualTo(golden("effect-capstone-http.golden"));
  }

  private String exchange(UUID id, String body) throws Exception {
    MvcResult result = place(id, body);
    String answer = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    // Amounts keep the digits the endpoint wrote: 43.50, where a double would print 43.5
    JsonMapper mapper =
        JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    JsonNode tree = mapper.readTree(answer);
    if (tree.has("success")) {
      // Only these two, so a field that named the case would not pass unseen
      assertThat(tree.propertyNames()).containsExactlyInAnyOrder("success", "error");
      // The starter writes an error's two fields in an order that differs from one JVM to the next
      ObjectNode ordered = mapper.createObjectNode();
      ordered.set("success", tree.get("success"));
      ordered.set("error", tree.get("error"));
      tree = ordered;
    }
    String pretty =
        mapper.writerWithDefaultPrettyPrinter().writeValueAsString(tree).replace("\r\n", "\n");
    return "POST /orders/"
        + id
        + "/placement\n"
        + body
        + "\n\nHTTP "
        + result.getResponse().getStatus()
        + "\n"
        + pretty
        + "\n";
  }

  private static String golden(String name) {
    try (InputStream in = OrderControllerTest.class.getResourceAsStream("/golden/" + name)) {
      assertThat(in).as("golden file " + name).isNotNull();
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
