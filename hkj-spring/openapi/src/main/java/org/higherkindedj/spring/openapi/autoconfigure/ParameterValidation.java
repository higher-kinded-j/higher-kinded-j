// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.autoconfigure;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedParameterizedType;
import java.lang.reflect.AnnotatedType;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.core.MethodParameter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.validation.Errors;
import org.springframework.validation.annotation.Validated;
import org.springframework.validation.annotation.ValidationAnnotationUtils;
import org.springframework.web.method.HandlerMethod;

/**
 * The exceptions Spring can raise when it validates a handler method's parameters before the method
 * runs, read from the method's declaration as Spring MVC reads it. A parameter is validated when it
 * carries:
 *
 * <ul>
 *   <li>{@code @Valid}, {@code @Validated}, or another annotation whose name begins with {@code
 *       Valid}, as Spring reads validation hints. Its argument resolver raises {@code
 *       MethodArgumentNotValidException}, unless an {@code Errors} or {@code BindingResult}
 *       parameter follows it and receives the failures;
 *   <li>a Bean Validation constraint, such as {@code @Min(1)}, or a constraint or {@code @Valid} on
 *       a container's elements, such as {@code List<@NotBlank String>}. Spring's method validation
 *       raises {@code HandlerMethodValidationException}, and checks a {@code @Valid} parameter of
 *       the same method too.
 * </ul>
 *
 * <p>A controller annotated {@code @Validated} is validated by a proxy instead, which raises {@code
 * ConstraintViolationException}, or {@code MethodValidationException} when Spring Boot adapts
 * violations, for a constrained or {@code @Valid} parameter. A constraint on the method itself,
 * across its parameters, is not read.
 */
final class ParameterValidation {

  static final String ARGUMENT_NOT_VALID =
      "org.springframework.web.bind.MethodArgumentNotValidException";
  static final String HANDLER_METHOD_VALIDATION =
      "org.springframework.web.method.annotation.HandlerMethodValidationException";
  static final String METHOD_VALIDATION =
      "org.springframework.validation.method.MethodValidationException";
  static final String CONSTRAINT_VIOLATION = "jakarta.validation.ConstraintViolationException";

  private static final String CONSTRAINT = "jakarta.validation.Constraint";
  private static final String VALID = "jakarta.validation.Valid";

  private ParameterValidation() {}

  /**
   * Returns the names of the exceptions a failed validation of the method's parameters can raise
   * before it runs.
   *
   * @param handlerMethod the handler method
   * @return the exception class names; empty when no parameter is validated, or a {@code
   *     BindingResult} keeps every failure
   */
  static Set<String> failures(HandlerMethod handlerMethod) {
    MethodParameter[] parameters = handlerMethod.getMethodParameters();
    boolean proxied =
        AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), Validated.class);
    boolean methodValidated =
        !proxied && Arrays.stream(parameters).anyMatch(ParameterValidation::isConstrained);
    Set<String> failures = new LinkedHashSet<>();
    for (int i = 0; i < parameters.length; i++) {
      MethodParameter parameter = parameters[i];
      boolean validated = isValidated(parameter);
      boolean keptByErrors =
          i + 1 < parameters.length
              && Errors.class.isAssignableFrom(parameters[i + 1].getParameterType());
      if (validated && !keptByErrors) {
        failures.add(ARGUMENT_NOT_VALID);
      }
      if (proxied && (validated || isConstrained(parameter))) {
        failures.add(CONSTRAINT_VIOLATION);
        failures.add(METHOD_VALIDATION);
      }
    }
    if (methodValidated) {
      failures.add(HANDLER_METHOD_VALIDATION);
    }
    return failures;
  }

  private static boolean isValidated(MethodParameter parameter) {
    return Arrays.stream(parameter.getParameterAnnotations())
        .anyMatch(
            annotation -> ValidationAnnotationUtils.determineValidationHints(annotation) != null);
  }

  private static boolean isConstrained(MethodParameter parameter) {
    if (MergedAnnotations.from(parameter.getParameterAnnotations()).isPresent(CONSTRAINT)) {
      return true;
    }
    MergedAnnotations elements = MergedAnnotations.from(elementAnnotations(parameter));
    return elements.isPresent(CONSTRAINT) || elements.isPresent(VALID);
  }

  /** The annotations on a parameter's type arguments, as Spring's method validation reads them. */
  private static Annotation[] elementAnnotations(MethodParameter parameter) {
    Method method = parameter.getMethod();
    if (method == null
        || !(method.getAnnotatedParameterTypes()[parameter.getParameterIndex()]
            instanceof AnnotatedParameterizedType parameterized)) {
      return new Annotation[0];
    }
    return Arrays.stream(parameterized.getAnnotatedActualTypeArguments())
        .map(AnnotatedType::getAnnotations)
        .flatMap(Arrays::stream)
        .toArray(Annotation[]::new);
  }
}
