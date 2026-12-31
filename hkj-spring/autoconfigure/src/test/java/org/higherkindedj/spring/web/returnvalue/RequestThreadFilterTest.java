// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.vstream.VStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.method.support.HandlerMethodReturnValueHandler;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("A path's response waits until the request's thread has left the filters")
class RequestThreadFilterTest {

  private final RequestThreadFilter filter = new RequestThreadFilter();
  private final MockHttpServletRequest request = new MockHttpServletRequest();
  private final MockHttpServletResponse response = new MockHttpServletResponse();
  private final ServletWebRequest webRequest = new ServletWebRequest(request, response);

  static Stream<Arguments> handlers() {
    JsonMapper json = JsonMapper.builder().build();
    return Stream.of(
        Arguments.of(
            new VTaskPathReturnValueHandler(json, 500, false, 30000, null),
            Path.vtask(() -> "done")),
        Arguments.of(
            new CompletableFuturePathReturnValueHandler(json, 500, false, 30000),
            Path.future(CompletableFuture.completedFuture("done"))),
        Arguments.of(
            new VStreamPathReturnValueHandler(json, 500, false, 30000, null),
            Path.vstream(VStream.of("done"))));
  }

  @ParameterizedTest
  @MethodSource("handlers")
  @DisplayName("a handler writes nothing before then, and all of it after")
  void theHandlerWaits(HandlerMethodReturnValueHandler handler, Object path) throws Exception {
    request.setAsyncSupported(true);
    WebAsyncUtils.getAsyncManager(webRequest)
        .setAsyncWebRequest(new StandardServletAsyncWebRequest(request, response));

    filter.doFilter(
        request,
        response,
        (_, _) -> {
          try {
            handler.handleReturnValue(
                path, Mockito.mock(MethodParameter.class), new ModelAndViewContainer(), webRequest);
          } catch (Exception e) {
            throw new ServletException(e);
          }
          // Once the answer is waiting for this thread, it cannot have been written
          await().until(() -> RequestThreadFilter.leftBy(webRequest).getNumberOfDependents() > 0);
          assertThat(response.isCommitted()).isFalse();
          assertThat(response.getContentAsString()).isEmpty();
        });

    await().until(() -> WebAsyncUtils.getAsyncManager(webRequest).hasConcurrentResult());
    assertThat(response.getContentAsString()).contains("\"done\"");
  }

  @Test
  @DisplayName("without the filter there is nothing to wait for")
  void withoutTheFilter() {
    assertThat(RequestThreadFilter.leftBy(webRequest)).isCompleted();
  }

  @Test
  @DisplayName("a chain that throws has been left too")
  void aChainThatThrows() {
    FilterChain failing =
        (_, _) -> {
          throw new ServletException("refused");
        };

    assertThatThrownBy(() -> filter.doFilter(request, response, failing)).hasMessage("refused");
    assertThat(RequestThreadFilter.leftBy(webRequest)).isCompleted();
  }

  @Test
  @DisplayName("a forward inside the request leaves with the request")
  void aForwardLeavesWithTheRequest() throws Exception {
    filter.doFilter(
        request,
        response,
        (_, _) -> {
          CompletableFuture<?> outer = RequestThreadFilter.leftBy(webRequest);
          filter.doFilter(request, response, (_, _) -> {});
          assertThat(RequestThreadFilter.leftBy(webRequest)).isSameAs(outer).isNotDone();
        });
  }

  @Test
  @DisplayName("a later dispatch has a thread of its own to wait for")
  void aLaterDispatchIsWaitedForAgain() throws Exception {
    filter.doFilter(request, response, (_, _) -> {});
    List<Boolean> done = new ArrayList<>();
    filter.doFilter(
        request, response, (_, _) -> done.add(RequestThreadFilter.leftBy(webRequest).isDone()));

    assertThat(done).containsExactly(false);
    assertThat(RequestThreadFilter.leftBy(webRequest)).isCompleted();
  }
}
