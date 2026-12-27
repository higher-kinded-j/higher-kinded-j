// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A path the starter answers on a thread of its own is answered once, whether or not the controller
 * method has {@code @ResponseBody}: Spring's second dispatch of the settled request writes nothing
 * and renders no view.
 */
@WebMvcTest
// MockMvc prints as perform returns, while another thread may still be writing the response
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@DisplayName("A VTaskPath, VStreamPath or CompletableFuturePath is answered once")
class AsyncPathFromPlainControllerTest {

  /** An element Spring would name a view after, where a number has no handler at all. */
  public record Item(String name) {}

  @Configuration(proxyBeanMethods = false)
  @Import({PlainController.class, BodyController.class})
  static class SliceConfiguration {}

  @Controller
  @RequestMapping("/plain")
  static class PlainController extends Paths {}

  @RestController
  @RequestMapping("/body")
  static class BodyController extends Paths {}

  /** The same methods for both controllers, so only {@code @ResponseBody} differs. */
  abstract static class Paths {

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
          /plain/stream-number | event: complete
          /plain/stream-item   | event: complete
          /body/task-number    | 42
          /body/task-item      | {"name":"x"}
          /body/future-number  | 42
          /body/future-item    | {"name":"x"}
          /body/stream-number  | event: complete
          /body/stream-item    | event: complete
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
  }
}
