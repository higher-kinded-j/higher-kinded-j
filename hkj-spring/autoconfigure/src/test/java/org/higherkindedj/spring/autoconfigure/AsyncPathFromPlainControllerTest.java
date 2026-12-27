// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * A path the starter answers on a thread of its own is answered once, whether or not the controller
 * method has {@code @ResponseBody}: Spring's second dispatch of the settled request renders no
 * view, and asks no {@code ResponseBodyAdvice} for a body to write after the handler's.
 */
@WebMvcTest
// MockMvc prints as perform returns, while another thread may still be writing the response
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("A VTaskPath, VStreamPath or CompletableFuturePath is answered once")
class AsyncPathFromPlainControllerTest {

  /**
   * An element Spring takes for a model attribute, so it looks for a view named after the request
   * path, where a number has no handler at all.
   */
  public record Item(String name) {}

  @Configuration(proxyBeanMethods = false)
  @Import({PlainController.class, BodyController.class, CountingAdvice.class})
  static class SliceConfiguration {}

  /** Counts the bodies Spring's own {@code @ResponseBody} handler is asked to write. */
  @ControllerAdvice
  static class CountingAdvice implements ResponseBodyAdvice<Object> {

    private final AtomicInteger bodies = new AtomicInteger();

    @Override
    public boolean supports(
        MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
      return true;
    }

    @Override
    public @Nullable Object beforeBodyWrite(
        @Nullable Object body,
        MethodParameter returnType,
        MediaType selectedContentType,
        Class<? extends HttpMessageConverter<?>> selectedConverterType,
        ServerHttpRequest request,
        ServerHttpResponse response) {
      bodies.incrementAndGet();
      return body;
    }
  }

  @Controller
  @RequestMapping("/plain")
  static class PlainController extends PathMethods {}

  @RestController
  @RequestMapping("/body")
  static class BodyController extends PathMethods {}

  /** The same methods for both controllers, so only {@code @ResponseBody} differs. */
  abstract static class PathMethods {

    @GetMapping("/task-number")
    VTaskPath<Integer> taskNumber() {
      return Path.vtask(() -> 42);
    }

    @GetMapping("/task-item")
    VTaskPath<Item> taskItem() {
      return Path.vtask(() -> new Item("x"));
    }

    @GetMapping("/future-number")
    CompletableFuturePath<Integer> futureNumber() {
      return Path.future(CompletableFuture.completedFuture(42));
    }

    @GetMapping("/future-item")
    CompletableFuturePath<Item> futureItem() {
      return Path.future(CompletableFuture.completedFuture(new Item("x")));
    }

    @GetMapping("/stream-number")
    VStreamPath<Integer> streamNumber() {
      return Path.vstream(VStream.fromList(List.of(1, 2)));
    }

    @GetMapping("/stream-item")
    VStreamPath<Item> streamItem() {
      return Path.vstream(VStream.fromList(List.of(new Item("x"))));
    }
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private CountingAdvice advice;

  @BeforeEach
  void countFromZero() {
    advice.bodies.set(0);
  }

  @ParameterizedTest(name = "{0}")
  @DisplayName("with the body the handler wrote, and no view")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          /plain/task-number   | 42
          /plain/task-item     | {"name":"x"}
          /plain/future-number | 42
          /plain/future-item   | {"name":"x"}
          /plain/stream-number | data:
          /plain/stream-item   | data:
          /body/task-number    | 42
          /body/task-item      | {"name":"x"}
          /body/future-number  | 42
          /body/future-item    | {"name":"x"}
          /body/stream-number  | data:
          /body/stream-item    | data:
          """)
  void answeredOnce(String path, String body) throws Exception {
    MvcResult started = mockMvc.perform(get(path)).andReturn();
    assertThat(started.getRequest().isAsyncStarted()).isTrue();
    started.getAsyncResult(5000);

    MockHttpServletResponse response =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsString()).contains(body);
    assertThat(response.getForwardedUrl()).as("a view rendered after the body").isNull();
    assertThat(advice.bodies)
        .as("bodies Spring was asked to write after the handler's")
        .hasValue(0);
  }

  @Test
  @DisplayName("and a stream ends with its last element and then its complete event")
  void streamEndsWhole() throws Exception {
    MvcResult started = mockMvc.perform(get("/plain/stream-number")).andReturn();
    started.getAsyncResult(5000);

    String events =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();

    assertThat(events).containsSubsequence("data: 1", "data: 2", "event: complete");
    assertThat(events.strip()).endsWith("data: {\"done\":true}");
  }
}
