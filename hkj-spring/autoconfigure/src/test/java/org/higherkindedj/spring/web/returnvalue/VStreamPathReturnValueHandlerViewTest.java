// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verify;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vtask.VTask;
import org.higherkindedj.spring.actuator.HkjMetricsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.ViewResolver;
import org.springframework.web.servlet.view.FragmentsRendering;
import org.springframework.web.servlet.view.RedirectView;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("VStreamPath streams of views")
class VStreamPathReturnValueHandlerViewTest {

  private static final String COMPLETE = "event: complete\ndata: {\"done\":true}\n\n";

  @Mock private HkjMetricsService metrics;

  private final StaticWebApplicationContext context = new StaticWebApplicationContext();
  private final AtomicInteger renders = new AtomicInteger();
  private VStreamPathReturnValueHandler handler;
  private MockHttpServletRequest request;
  private MockHttpServletResponse response;
  private ModelAndViewContainer container;
  private StandardServletAsyncWebRequest asyncRequest;
  private WebAsyncManager async;

  @BeforeEach
  void setUp() {
    handler =
        new VStreamPathReturnValueHandler(JsonMapper.builder().build(), 500, true, 30000, metrics);
    ViewResolver resolver =
        (name, locale) ->
            (model, req, res) -> {
              renders.incrementAndGet();
              res.getWriter().write("<b>" + name + "</b>");
            };
    context.refresh();
    context.getBeanFactory().registerSingleton("views", resolver);
    newRequest();
  }

  @AfterEach
  void tearDown() {
    context.close();
  }

  private void newRequest() {
    request = new MockHttpServletRequest();
    request.setAsyncSupported(true);
    request.setAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE, context);
    response = new MockHttpServletResponse();
    container = new ModelAndViewContainer();
    asyncRequest = new StandardServletAsyncWebRequest(request, response);
    async = WebAsyncUtils.getAsyncManager(request);
    async.setAsyncWebRequest(asyncRequest);
  }

  private static MethodParameter typeOf(String name) throws Exception {
    return new MethodParameter(Streams.class.getDeclaredMethod(name), -1);
  }

  private void start(String name, VStreamPath<?> path) throws Exception {
    handler.handleReturnValue(
        path, typeOf(name), container, new ServletWebRequest(request, response));
  }

  private Object result() {
    await().atMost(Duration.ofSeconds(2)).until(async::hasConcurrentResult);
    return async.getConcurrentResult();
  }

  private String streamed(String name, VStreamPath<?> path) throws Exception {
    start(name, path);
    assertThat(result()).isNull();
    assertThat(response.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
    return response.getContentAsString();
  }

  @Test
  @DisplayName("Two named views are each rendered once, including the first")
  void rendersEachViewOnce() throws Exception {
    assertThat(streamed("views", Path.vstreamOf(new ModelAndView("one"), new ModelAndView("two"))))
        .isEqualTo("data: <b>one</b>\n\ndata: <b>two</b>\n\n" + COMPLETE);
    assertThat(renders).hasValue(2);
    verify(metrics).recordVStreamElements(2);
  }

  @Test
  @DisplayName("A shared ModelAndView takes each request's model and locale in isolation")
  void sharedViewIsCopied() throws Exception {
    View view =
        (model, req, res) -> {
          Object visitor =
              RequestContextHolder.currentRequestAttributes()
                  .getAttribute("visitor", RequestAttributes.SCOPE_REQUEST);
          res.getWriter()
              .write(model.get("name") + " " + visitor + " " + LocaleContextHolder.getLocale());
        };
    ModelAndView shared = new ModelAndView(view);
    request.setPreferredLocales(List.of(Locale.FRENCH));
    request.setAttribute("visitor", "one");
    container.addAttribute("name", "Ada");
    assertThat(streamed("views", Path.vstreamOf(shared)))
        .isEqualTo("data: Ada one fr\n\n" + COMPLETE);

    newRequest();
    request.setPreferredLocales(List.of(Locale.GERMAN));
    request.setAttribute("visitor", "two");
    container.addAttribute("name", "Eve");
    assertThat(streamed("views", Path.vstreamOf(shared)))
        .isEqualTo("data: Eve two de\n\n" + COMPLETE);
    assertThat(shared.getModel()).isEmpty();
  }

  @Test
  @DisplayName("An event keeps its id and name and has a data line for each HTML line")
  void eventFieldsAndLineEndings() throws Exception {
    View view = (model, req, res) -> res.getWriter().write("a\nb\r\nc\rd\u0085e");
    var event = ServerSentEvent.builder(view).id("7").event("changed").build();
    assertThat(streamed("events", Path.vstreamOf(event)))
        .isEqualTo("id:7\nevent:changed\ndata: a\ndata: b\ndata: c\ndata: d\u0085e\n\n" + COMPLETE);
  }

  @Test
  @DisplayName("A collection of views renders as one event")
  void rendersACollection() throws Exception {
    assertThat(
            streamed(
                "collection",
                Path.vstreamOf(List.of(new ModelAndView("one"), new ModelAndView("two")))))
        .isEqualTo("data: <b>one</b><b>two</b>\n\n" + COMPLETE);
  }

  @Test
  @DisplayName("A FragmentsRendering renders its fragments as one event")
  void rendersFragments() throws Exception {
    FragmentsRendering fragments = FragmentsRendering.fragment("row").fragment("count").build();
    assertThat(streamed("fragments", Path.vstreamOf(fragments)))
        .isEqualTo("data: <b>row</b><b>count</b>\n\n" + COMPLETE);
  }

  @Test
  @DisplayName("A view cannot change the event stream's headers, locale or content type")
  void keepsResponseMetadataBack() throws Exception {
    Locale original = response.getLocale();
    View view =
        (model, req, res) -> {
          res.setHeader("X-View", "private");
          res.setLocale(Locale.JAPANESE);
          res.setContentType("text/html");
          res.getWriter().write("ok");
        };
    assertThat(streamed("direct", Path.vstreamOf(view))).isEqualTo("data: ok\n\n" + COMPLETE);
    assertThat(response.getHeader("X-View")).isNull();
    assertThat(response.getLocale()).isEqualTo(original);
    assertThat(response.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
  }

  @Test
  @DisplayName("A fragment writes UTF-8 bytes and can reset its own buffer")
  void writesBytesAndResets() throws Exception {
    View view =
        (model, req, res) -> {
          assertThat(res.getCharacterEncoding()).isEqualTo("UTF-8");
          res.getWriter().write("discarded");
          res.reset();
          res.getOutputStream().write("é".getBytes(StandardCharsets.UTF_8));
        };
    assertThat(streamed("direct", Path.vstreamOf(view))).isEqualTo("data: é\n\n" + COMPLETE);
  }

  @Test
  @DisplayName("A fragment cannot change cookies, lengths or headers of the response")
  void keepsOtherHeadersBack() throws Exception {
    View view =
        (model, req, res) -> {
          res.setCharacterEncoding("ISO-8859-1");
          res.setContentLength(1);
          res.setContentLengthLong(2);
          res.setBufferSize(512);
          res.addCookie(new Cookie("private", "value"));
          res.setDateHeader("Date", 1);
          res.addDateHeader("Expires", 2);
          res.setIntHeader("X-Count", 3);
          res.addIntHeader("X-Count", 4);
          res.addHeader("X-View", "private");
          res.setTrailerFields(() -> Map.of("X-Trailer", "private"));
          res.getWriter().write("ok");
        };
    assertThat(streamed("direct", Path.vstreamOf(view))).isEqualTo("data: ok\n\n" + COMPLETE);
    assertThat(response.getCookies()).isEmpty();
    assertThat(response.getHeaderNames())
        .doesNotContain("Content-Length", "Date", "Expires", "X-Count", "X-View");
    assertThat(response.getCharacterEncoding()).isEqualTo("UTF-8");
  }

  @Test
  @DisplayName("A fragment cannot send an error or redirect through the response")
  void refusesResponseChanges() {
    List<View> views =
        List.of(
            (model, req, res) -> res.sendError(500),
            (model, req, res) -> res.sendError(500, "failure"),
            (model, req, res) -> res.sendRedirect("/other", 303, true),
            (model, req, res) -> res.addHeader("location", "/other"));
    for (View view : views) {
      var fragments = new StreamedFragments(request, response, Map.of());
      assertThatThrownBy(() -> fragments.render(view)).isInstanceOf(IllegalStateException.class);
      assertThat(response.isCommitted()).isFalse();
      assertThat(response.getHeader("Location")).isNull();
    }
  }

  @Test
  @DisplayName("A checked failure still clears the request and locale from the rendering thread")
  void clearsContextAfterFailure() {
    var fragments = new StreamedFragments(request, response, Map.of());
    View view =
        (model, req, res) -> {
          throw new IOException("missing template");
        };
    assertThatThrownBy(() -> fragments.render(view))
        .isInstanceOf(IllegalStateException.class)
        .hasCauseInstanceOf(IOException.class);
    assertThat(RequestContextHolder.getRequestAttributes()).isNull();
    assertThat(LocaleContextHolder.getLocaleContext()).isNull();
  }

  @Test
  @DisplayName("A named view without a resolver fails before the response is claimed")
  void missingResolver() throws Exception {
    request.removeAttribute(DispatcherServlet.WEB_APPLICATION_CONTEXT_ATTRIBUTE);
    start("views", Path.vstreamOf(new ModelAndView("missing")));
    assertThat(result())
        .isInstanceOfSatisfying(
            IllegalStateException.class,
            error -> assertThat(error).hasMessageContaining("missing"));
    assertThat(response.isCommitted()).isFalse();
  }

  @Test
  @DisplayName("A collection holding something other than a view is refused")
  void refusesInvalidCollection() throws Exception {
    start("collection", Path.vstreamOf(List.of(42)));
    assertThat(result())
        .isInstanceOfSatisfying(
            IllegalStateException.class,
            error -> assertThat(error).hasMessageContaining("Integer"));
    assertThat(response.isCommitted()).isFalse();
  }

  @Test
  @DisplayName("A failed first template leaves even its status and flush to Spring")
  void firstTemplateFailure() throws Exception {
    IllegalStateException failure = new IllegalStateException("missing template");
    View view =
        (model, req, res) -> {
          res.setStatus(418);
          res.getWriter().write("partial");
          res.flushBuffer();
          throw failure;
        };
    start("direct", Path.vstreamOf(view));
    assertThat(result()).isSameAs(failure);
    assertThat(response.isCommitted()).isFalse();
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsString()).isEmpty();
    verify(metrics).recordVStreamError("IllegalStateException");
    verify(metrics).recordVStreamElements(0);
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  @DisplayName("A redirect is refused whether it calls sendRedirect or sets Location")
  void refusesRedirect(boolean compatible) throws Exception {
    RedirectView redirect = new RedirectView("/other");
    redirect.setHttp10Compatible(compatible);
    start("direct", Path.vstreamOf(redirect));
    assertThat(result())
        .isInstanceOfSatisfying(
            IllegalStateException.class,
            error -> assertThat(error).hasMessageContaining("fragment"));
    assertThat(response.getHeader("Location")).isNull();
    assertThat(response.isCommitted()).isFalse();
  }

  @Test
  @DisplayName("A failed first pull is passed to Spring without writing a JSON error")
  void firstPullFailure() throws Exception {
    IllegalArgumentException failure = new IllegalArgumentException("offline");
    start("views", Path.vstream(VStream.<ModelAndView>fail(failure)));
    assertThat(result()).isSameAs(failure);
    assertThat(response.isCommitted()).isFalse();
    assertThat(response.getContentAsString()).isEmpty();
    verify(metrics).recordVStreamError("IllegalArgumentException");
  }

  @Test
  @DisplayName("A skipped element does not commit the response before the first template fails")
  void skipsBeforeFirstFailure() throws Exception {
    IllegalStateException failure = new IllegalStateException("missing template");
    View broken =
        (model, req, res) -> {
          throw failure;
        };
    View ignored = (model, req, res) -> res.getWriter().write("ignored");
    start("direct", Path.vstreamOf(ignored, broken).filter(view -> view != ignored));
    assertThat(result()).isSameAs(failure);
    assertThat(response.isCommitted()).isFalse();
    assertThat(response.getContentAsString()).isEmpty();
  }

  @Test
  @DisplayName("A failed later template ends the stream with an error event")
  void laterTemplateFailure() throws Exception {
    View broken =
        (model, req, res) -> {
          throw new IllegalStateException("missing template");
        };
    String body =
        streamed("views", Path.vstreamOf(new ModelAndView("first"), new ModelAndView(broken)));
    assertThat(body)
        .startsWith("data: <b>first</b>\n\nevent: error\n")
        .contains("missing template")
        .doesNotContain("event: complete");
    verify(metrics).recordVStreamError("IllegalStateException");
    verify(metrics).recordVStreamElements(1);
  }

  @Test
  @DisplayName("The first timeout answers with an empty event stream")
  void timeoutBeforeFirstEvent() throws Exception {
    CountDownLatch waiting = new CountDownLatch(1);
    start("views", waitingStream(waiting, false));
    assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();
    asyncRequest.onTimeout(new AsyncEvent(request.getAsyncContext()));
    assertThat(result()).isNull();
    assertEmptyEventStream();
    verify(metrics).recordVStreamError("timeout");
    verify(metrics).recordVStreamElements(0);
  }

  @Test
  @DisplayName("A shutdown before the first event answers with an empty event stream")
  void shutdownBeforeFirstEvent() throws Exception {
    handler.endOpenStreams();
    start("views", Path.vstreamOf(new ModelAndView("first")));
    assertThat(result()).isNull();
    assertEmptyEventStream();
    verify(metrics).recordVStreamAborted("ApplicationShutdown");
    verify(metrics).recordVStreamElements(0);
  }

  @Test
  @DisplayName("A shutdown after a view ends the stream with an error event")
  void shutdownAfterFirstEvent() throws Exception {
    CountDownLatch waiting = new CountDownLatch(1);
    start("views", waitingStream(waiting, true));
    assertThat(waiting.await(2, TimeUnit.SECONDS)).isTrue();
    handler.endOpenStreams();
    assertThat(result()).isNull();
    assertThat(response.getContentAsString())
        .startsWith("data: <b>first</b>\n\nevent: error\n")
        .doesNotContain("event: complete");
    verify(metrics).recordVStreamAborted("ApplicationShutdown");
    verify(metrics).recordVStreamElements(1);
  }

  private static VStreamPath<ModelAndView> waitingStream(
      CountDownLatch waiting, boolean emitFirst) {
    return Path.vstream(
        VStream.of(1, 2)
            .mapTask(
                n ->
                    VTask.of(
                        () -> {
                          if (!emitFirst || n == 2) {
                            waiting.countDown();
                            new CountDownLatch(1).await();
                          }
                          return new ModelAndView("first");
                        })));
  }

  private void assertEmptyEventStream() throws Exception {
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
    assertThat(response.getContentAsString()).isEmpty();
  }

  @Test
  @DisplayName("A string is still JSON, even on a controller")
  void stringIsData() throws Exception {
    assertThat(streamed("strings", Path.vstreamOf("users/list")))
        .isEqualTo("data: \"users/list\"\n\n" + COMPLETE);
    assertThat(handler.writesBody(typeOf("strings"))).isTrue();
  }

  @Test
  @DisplayName("A response body still writes a ModelAndView as JSON")
  void responseBodyIsJson() throws Exception {
    assertThat(streamed("body", Path.vstreamOf(new ModelAndView("users/list"))))
        .startsWith("data: {")
        .contains("\"viewName\":\"users/list\"")
        .endsWith(COMPLETE);
    assertThat(renders).hasValue(0);
    assertThat(handler.writesBody(typeOf("body"))).isTrue();
  }

  @Test
  @DisplayName("A declared stream of views is not a response body")
  void viewsAreNotBodies() throws Exception {
    for (String name : List.of("views", "direct", "events", "fragments", "collection")) {
      assertThat(handler.writesBody(typeOf(name))).as(name).isFalse();
    }
  }

  @Test
  @DisplayName("An element of the wrong type names its class in the error")
  void notAView() throws Exception {
    start("views", Path.vstreamOf(42));
    assertThat(result())
        .isInstanceOfSatisfying(
            IllegalStateException.class,
            error -> assertThat(error).hasMessageContaining("Integer"));
    assertThat(response.isCommitted()).isFalse();
  }

  @Controller
  @SuppressWarnings("unused")
  static class Streams {
    VStreamPath<ModelAndView> views() {
      return Path.vstreamOf(new ModelAndView("row"));
    }

    VStreamPath<View> direct() {
      return Path.vstreamOf(new RedirectView("/"));
    }

    VStreamPath<ServerSentEvent<View>> events() {
      return Path.vstreamOf(ServerSentEvent.<View>builder().build());
    }

    VStreamPath<FragmentsRendering> fragments() {
      return Path.vstreamOf(FragmentsRendering.fragment("row").build());
    }

    VStreamPath<List<ModelAndView>> collection() {
      return Path.vstreamOf(List.of(new ModelAndView("row")));
    }

    VStreamPath<String> strings() {
      return Path.vstreamOf("row");
    }

    @ResponseBody
    VStreamPath<ModelAndView> body() {
      return views();
    }
  }
}
