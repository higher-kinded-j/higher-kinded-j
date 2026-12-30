// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.BeanFactoryUtils;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.http.HttpHeaders;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.View;
import org.springframework.web.servlet.ViewResolver;
import org.springframework.web.servlet.support.RequestContextUtils;
import org.springframework.web.servlet.view.FragmentsRendering;

/** Renders each event's views into a private buffer on the stream's thread. */
final class StreamedFragments {
  private final HttpServletRequest request;
  private final HttpServletResponse response;
  private final Map<String, Object> model;
  private final Locale locale;
  private final List<ViewResolver> resolvers;

  static boolean declaredBy(MethodParameter returnType) {
    if (EitherPathReturnValueHandler.isResponseBody(returnType)) {
      return false;
    }
    ResolvableType element =
        ResolvableType.forMethodParameter(returnType).as(VStreamPath.class).getGeneric(0);
    if (ServerSentEvent.class.isAssignableFrom(element.toClass())) {
      element = element.as(ServerSentEvent.class).getGeneric(0);
    }
    return EitherPathReturnValueHandler.isView(element);
  }

  StreamedFragments(
      HttpServletRequest request, HttpServletResponse response, Map<String, Object> model) {
    this.request = request;
    this.response = response;
    this.model = new LinkedHashMap<>(model);
    locale = RequestContextUtils.getLocale(request);
    var context = RequestContextUtils.findWebApplicationContext(request);
    resolvers =
        context == null
            ? List.of()
            : BeanFactoryUtils.beansOfTypeIncludingAncestors(context, ViewResolver.class)
                .values()
                .stream()
                .sorted(AnnotationAwareOrderComparator.INSTANCE)
                .toList();
  }

  String render(Object element) {
    CapturedResponse captured = new CapturedResponse(response);
    RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request, captured));
    LocaleContextHolder.setLocale(locale);
    try {
      FragmentsRendering fragments = FragmentsRendering.fragments(views(element)).build();
      fragments.resolveNestedViews(this::resolved, locale);
      fragments.render(model, request, captured);
      return captured.html();
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new IllegalStateException("Could not render a stream fragment", e);
    } finally {
      LocaleContextHolder.resetLocaleContext();
      RequestContextHolder.resetRequestAttributes();
    }
  }

  private View resolved(String name, Locale locale) throws Exception {
    for (ViewResolver resolver : resolvers) {
      View view = resolver.resolveViewName(name, locale);
      if (view != null) {
        return view;
      }
    }
    throw new IllegalStateException("Could not resolve the stream fragment '" + name + "'");
  }

  private static List<ModelAndView> views(Object element) {
    return switch (element) {
      case FragmentsRendering fragments ->
          fragments.fragments().stream().map(StreamedFragments::copyOf).toList();
      case ModelAndView view -> List.of(copyOf(view));
      case View view -> List.of(new ModelAndView(view));
      case Collection<?> collection ->
          collection.stream()
              .map(
                  item -> {
                    if (item instanceof ModelAndView view) {
                      return copyOf(view);
                    }
                    throw notAView(item);
                  })
              .toList();
      default -> throw notAView(element);
    };
  }

  private static IllegalStateException notAView(@Nullable Object element) {
    return new IllegalStateException(
        "Expected a view in the stream, got "
            + (element == null ? "null" : element.getClass().getName()));
  }

  // Spring resolves the name and merges the model into the instance it renders.
  private static ModelAndView copyOf(ModelAndView original) {
    ModelAndView copy = new ModelAndView();
    if (original.isReference()) {
      copy.setViewName(original.getViewName());
    } else {
      copy.setView(original.getView());
    }
    copy.addAllObjects(original.getModel());
    return copy;
  }

  /** A fragment may write and flush its own body, but never commit or change the event stream. */
  private static final class CapturedResponse extends HttpServletResponseWrapper {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final PrintWriter writer = new PrintWriter(bytes, false, StandardCharsets.UTF_8);
    private final ServletOutputStream output =
        new ServletOutputStream() {
          @Override
          public void write(int value) {
            bytes.write(value);
          }

          @Override
          public boolean isReady() {
            return true;
          }

          @Override
          public void setWriteListener(WriteListener listener) {
            throw new UnsupportedOperationException("Write the stream fragment synchronously");
          }
        };

    CapturedResponse(HttpServletResponse response) {
      super(response);
    }

    String html() {
      writer.flush();
      return bytes.toString(StandardCharsets.UTF_8);
    }

    @Override
    public PrintWriter getWriter() {
      return writer;
    }

    @Override
    public ServletOutputStream getOutputStream() {
      return output;
    }

    @Override
    public String getCharacterEncoding() {
      return StandardCharsets.UTF_8.name();
    }

    @Override
    public void flushBuffer() {
      writer.flush();
    }

    @Override
    public void resetBuffer() {
      writer.flush();
      bytes.reset();
    }

    @Override
    public void reset() {
      resetBuffer();
    }

    @Override
    public void setContentType(String type) {}

    @Override
    public void setContentLength(int length) {}

    @Override
    public void setContentLengthLong(long length) {}

    @Override
    public void setCharacterEncoding(String charset) {}

    @Override
    public void setBufferSize(int size) {}

    @Override
    public void setLocale(Locale locale) {}

    @Override
    public void setStatus(int status) {}

    @Override
    public void addCookie(Cookie cookie) {}

    @Override
    public void setDateHeader(String name, long value) {}

    @Override
    public void addDateHeader(String name, long value) {}

    @Override
    public void setIntHeader(String name, int value) {}

    @Override
    public void addIntHeader(String name, int value) {}

    @Override
    public void setTrailerFields(Supplier<Map<String, String>> fields) {}

    @Override
    public void setHeader(String name, String value) {
      refuseLocation(name);
    }

    @Override
    public void addHeader(String name, String value) {
      refuseLocation(name);
    }

    @Override
    public void sendError(int status) {
      throw new IllegalStateException("A stream fragment cannot send an error");
    }

    @Override
    public void sendError(int status, String message) {
      sendError(status);
    }

    @Override
    public void sendRedirect(String location) {
      throw redirect();
    }

    @Override
    public void sendRedirect(String location, int status, boolean clearBuffer) {
      throw redirect();
    }

    private static void refuseLocation(String name) {
      if (HttpHeaders.LOCATION.equalsIgnoreCase(name)) {
        throw redirect();
      }
    }

    private static IllegalStateException redirect() {
      return new IllegalStateException(
          "Cannot redirect a stream of views. Send a fragment instead.");
    }
  }
}
