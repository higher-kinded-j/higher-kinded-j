// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.ObjectWriter;
import tools.jackson.databind.json.JsonMapper;

/**
 * Return value handler that converts {@link EitherOrBothPath} and {@link EitherOrBoth} (the
 * inclusive-or) return values from controller methods into HTTP responses.
 *
 * <p>{@code EitherOrBoth} models "success that may also carry non-fatal warnings", so this handler
 * has three branches rather than two:
 *
 * <ul>
 *   <li>{@code Right<A>} → success status (200, or the {@code @ResponseStatus} on the handler) with
 *       the value as the JSON body.
 *   <li>{@code Both<W, A>} → the same success status with the value as the JSON body, and the
 *       warnings surfaced (never silently dropped) in the {@value #WARNINGS_HEADER} response header
 *       as JSON.
 *   <li>{@code Left<W>} → 4xx/5xx with the warnings as the JSON error body; the status is the one
 *       the warnings declare ({@link HttpStatusCarrier} or {@link ErrorStatus @ErrorStatus}, on the
 *       value or agreed by every element), or else the one the supplied {@link
 *       ErrorStatusCodeStrategy} resolves, matching {@link EitherPathReturnValueHandler}.
 * </ul>
 *
 * <p>If a {@code Left} value implements {@link HttpHeaderCarrier}, its headers are copied onto the
 * response before the body is written.
 *
 * @see EitherOrBothPath
 * @see EitherOrBoth
 * @see ErrorStatusCodeStrategy
 */
public class EitherOrBothPathReturnValueHandler implements BodyWritingHandler {

  /** Response header carrying the JSON-encoded warnings of a {@code Both} result. */
  public static final String WARNINGS_HEADER = "X-Hkj-Warnings";

  /**
   * Response header carrying how many warnings of a {@code Both} result did not fit in {@value
   * #WARNINGS_HEADER}. Absent when they all did.
   */
  public static final String WARNINGS_OMITTED_HEADER = "X-Hkj-Warnings-Omitted";

  /** The default for the most bytes {@value #WARNINGS_HEADER} may hold: 4096. */
  public static final int DEFAULT_WARNINGS_HEADER_MAX_BYTES = 4096;

  private static final Logger log =
      LoggerFactory.getLogger(EitherOrBothPathReturnValueHandler.class);

  private final ObjectWriter objectWriter;

  /**
   * Writes the warnings header. A header carries only ISO-8859-1, and Tomcat drops one holding any
   * other character, so each character outside ASCII is written as its JSON escape.
   */
  private final ObjectWriter headerWriter;

  private final JsonMapper jsonMapper;
  private final int warningsHeaderMaxBytes;
  private final int defaultErrorStatus;
  private final ErrorStatusCodeStrategy errorStatusCodeStrategy;

  /**
   * Backward-compatible constructor: a {@code Left} takes the status it declares, or else the one
   * the heuristics give.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for a {@code Left} when no rule matches
   */
  public EitherOrBothPathReturnValueHandler(JsonMapper jsonMapper, int defaultErrorStatus) {
    this(jsonMapper, defaultErrorStatus, new DefaultErrorStatusCodeStrategy(Map.of()));
  }

  /**
   * Creates a new handler with the specified settings.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for a {@code Left} when no rule matches
   * @param errorStatusCodeStrategy the strategy that resolves the status code for a {@code Left}
   */
  public EitherOrBothPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy) {
    this(
        jsonMapper, defaultErrorStatus, errorStatusCodeStrategy, DEFAULT_WARNINGS_HEADER_MAX_BYTES);
  }

  /**
   * Creates a new handler with the specified settings and limit on the warnings header.
   *
   * @param jsonMapper the Jackson 3.x JsonMapper for JSON serialisation
   * @param defaultErrorStatus the default HTTP status code for a {@code Left} when no rule matches
   * @param errorStatusCodeStrategy the strategy that resolves the status code for a {@code Left}
   * @param warningsHeaderMaxBytes the most bytes the {@value #WARNINGS_HEADER} value may hold
   */
  public EitherOrBothPathReturnValueHandler(
      JsonMapper jsonMapper,
      int defaultErrorStatus,
      ErrorStatusCodeStrategy errorStatusCodeStrategy,
      int warningsHeaderMaxBytes) {
    this.jsonMapper = jsonMapper;
    this.warningsHeaderMaxBytes = warningsHeaderMaxBytes;
    this.objectWriter = jsonMapper.writer();
    this.headerWriter = objectWriter.with(JsonWriteFeature.ESCAPE_NON_ASCII);
    this.defaultErrorStatus = defaultErrorStatus;
    this.errorStatusCodeStrategy = errorStatusCodeStrategy;
  }

  @Override
  public boolean supportsReturnType(MethodParameter returnType) {
    Class<?> paramType = returnType.getParameterType();
    return EitherOrBothPath.class.isAssignableFrom(paramType)
        || EitherOrBoth.class.isAssignableFrom(paramType);
  }

  /**
   * Returns {@code true}: this handler writes the response body for every return type it supports.
   *
   * @param returnType the handler method's return type
   * @return {@code true}
   */
  @Override
  public boolean writesBody(MethodParameter returnType) {
    return true;
  }

  @Override
  public void handleReturnValue(
      @Nullable Object returnValue,
      MethodParameter returnType,
      ModelAndViewContainer mavContainer,
      NativeWebRequest webRequest) {

    mavContainer.setRequestHandled(true);
    HttpServletResponse response = webRequest.getNativeResponse(HttpServletResponse.class);

    if (response == null) {
      return;
    }

    EitherOrBoth<?, ?> eob = extractEitherOrBoth(returnValue);
    if (eob == null) {
      return;
    }

    int successStatus =
        SuccessStatusResolver.resolveSuccessStatus(returnType, HttpStatus.OK.value());

    eob.<Void>fold(
        warnings -> {
          writeErrorResponse(warnings, returnType, response);
          return null;
        },
        value -> {
          writeSuccessResponse(value, response, successStatus);
          return null;
        },
        (warnings, value) -> {
          writeBothResponse(warnings, value, returnType, response, successStatus);
          return null;
        });
  }

  @Nullable
  private EitherOrBoth<?, ?> extractEitherOrBoth(@Nullable Object returnValue) {
    if (returnValue instanceof EitherOrBothPath<?, ?> path) {
      return path.run();
    } else if (returnValue instanceof EitherOrBoth<?, ?> eob) {
      return eob;
    }
    return null;
  }

  private void writeErrorResponse(
      Object warnings, MethodParameter returnType, HttpServletResponse response) {
    try {
      // A one-shot Iterable Left would be exhausted by status resolution / header application and
      // reach the body writer empty; materialise it once (single values and re-traversable
      // payloads pass through unchanged).
      Object materialised = JsonResponses.materialiseErrors(warnings);
      int statusCode =
          ErrorResponseStatus.declaredBy(warnings, materialised)
              .orElseGet(
                  () ->
                      ErrorResponseStatus.checked(
                          errorStatusCodeStrategy.statusCodeFor(materialised, defaultErrorStatus),
                          "An ErrorStatusCodeStrategy",
                          materialised));
      response.setStatus(statusCode);
      ErrorResponseHeaders.applyTo(warnings, materialised, response);
      if (JsonResponses.isBodilessStatus(statusCode)) {
        return;
      }
      JsonResponses.setJsonContentType(response);

      Map<String, Object> errorBody =
          Map.of(
              "success",
              false,
              "error",
              JsonResponses.errorTree(objectWriter, returnType, materialised));
      objectWriter.writeValue(response.getWriter(), errorBody);
    } catch (Exception e) {
      throw new RuntimeException("Failed to write error response", e);
    }
  }

  private void writeSuccessResponse(Object value, HttpServletResponse response, int status) {
    try {
      response.setStatus(status);
      if (JsonResponses.hasSuccessBody(status, value)) {
        JsonResponses.setJsonContentType(response);
        objectWriter.writeValue(response.getWriter(), value);
      }
    } catch (Exception e) {
      throw new RuntimeException("Failed to write success response", e);
    }
  }

  private void writeBothResponse(
      Object warnings,
      Object value,
      MethodParameter returnType,
      HttpServletResponse response,
      int status) {
    try {
      response.setStatus(status);
      // Warnings are surfaced as a header so the success body stays the bare value.
      Object materialised = JsonResponses.materialiseErrors(warnings);
      writeWarnings(
          headerWriter.writeValueAsString(
              JsonResponses.errorTree(objectWriter, returnType, materialised)),
          response);
      if (JsonResponses.hasSuccessBody(status, value)) {
        JsonResponses.setJsonContentType(response);
        objectWriter.writeValue(response.getWriter(), value);
      }
    } catch (Exception e) {
      throw new RuntimeException("Failed to write success-with-warnings response", e);
    }
  }

  /**
   * Writes the warnings header, within its limit: a server fails the whole response when its
   * headers are too large. Of an array that is too long, the leading elements that fit are kept,
   * and {@value #WARNINGS_OMITTED_HEADER} counts the rest. Any other JSON cannot be shortened, so
   * it counts as one warning left out.
   *
   * @param json the warnings, as ASCII, so that each character is one byte
   */
  private void writeWarnings(String json, HttpServletResponse response) {
    if (json.length() <= warningsHeaderMaxBytes) {
      response.setHeader(WARNINGS_HEADER, json);
      return;
    }
    int end = 0;
    int kept = 0;
    int total = 0;
    try (JsonParser parser = jsonMapper.createParser(json)) {
      if (parser.nextToken() == JsonToken.START_ARRAY) {
        while (parser.nextToken() != JsonToken.END_ARRAY) {
          parser.skipChildren();
          parser.finishToken();
          total++;
          int elementEnd = (int) parser.currentLocation().getCharOffset();
          // One byte more, for the closing bracket.
          if (elementEnd < warningsHeaderMaxBytes) {
            end = elementEnd;
            kept = total;
          }
        }
      } else {
        total = 1;
      }
    }
    if (kept > 0) {
      response.setHeader(WARNINGS_HEADER, json.substring(0, end) + "]");
    }
    response.setHeader(WARNINGS_OMITTED_HEADER, Integer.toString(total - kept));
    log.warn(
        "Left {} of {} warnings out of the {} header, which may hold {} bytes",
        total - kept,
        total,
        WARNINGS_HEADER,
        warningsHeaderMaxBytes);
  }
}
