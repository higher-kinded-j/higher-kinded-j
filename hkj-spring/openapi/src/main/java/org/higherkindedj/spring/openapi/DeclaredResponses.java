// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Reads the responses a handler method declares by hand with {@link ApiResponse @ApiResponse}, from
 * the places springdoc reads them and in its order, so that where two declare the same status the
 * one springdoc used is the one read.
 */
final class DeclaredResponses {

  private DeclaredResponses() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * A response declared by hand.
   *
   * @param code the status code, as written
   * @param writesContent whether the declaration gives the response a body of its own, which is
   *     then left as written; one that does not, or that asks for the return type's schema, is
   *     given the body the handler writes
   */
  record Declared(String code, boolean writesContent) {}

  /**
   * Returns the responses {@code method} declares, keyed by status code.
   *
   * @param method the handler method; the declarations on its declaring class apply too
   * @return the declarations, the one springdoc uses for each code
   */
  static Map<String, Declared> of(Method method) {
    Class<?> declaringClass = method.getDeclaringClass();
    Map<String, Declared> declared = new LinkedHashMap<>();
    Operation operation = AnnotatedElementUtils.findMergedAnnotation(method, Operation.class);
    Stream<ApiResponse> fromOperation =
        operation == null ? Stream.empty() : Arrays.stream(operation.responses());
    Stream.of(
            fromOperation,
            AnnotatedElementUtils.findAllMergedAnnotations(method, ApiResponses.class).stream()
                .flatMap(responses -> Arrays.stream(responses.value())),
            AnnotatedElementUtils.findAllMergedAnnotations(declaringClass, ApiResponses.class)
                .stream()
                .flatMap(responses -> Arrays.stream(responses.value())),
            AnnotatedElementUtils.findMergedRepeatableAnnotations(method, ApiResponse.class)
                .stream(),
            AnnotatedElementUtils.findMergedRepeatableAnnotations(declaringClass, ApiResponse.class)
                .stream())
        .flatMap(responses -> responses)
        .forEach(
            response ->
                declared.put(
                    response.responseCode(),
                    new Declared(
                        response.responseCode(),
                        response.content().length > 0 && !response.useReturnTypeSchema())));
    return Map.copyOf(declared);
  }
}
