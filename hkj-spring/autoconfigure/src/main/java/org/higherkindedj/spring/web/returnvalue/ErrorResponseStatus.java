// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Internal helper that reads the HTTP status an error value declares for itself, through {@link
 * HttpStatusCarrier} or {@link ErrorStatus @ErrorStatus}. Centralised so every Effect Path
 * return-value handler that honours {@link HttpHeaderCarrier} honours a declared status the same
 * way, in the same places.
 *
 * <p>Resolution rules:
 *
 * <ul>
 *   <li>If {@code error} implements {@link HttpStatusCarrier}, its {@link
 *       HttpStatusCarrier#httpStatus()}.
 *   <li>Else if {@code error}'s class, or a supertype, carries {@link ErrorStatus @ErrorStatus},
 *       the first annotation Spring's type-hierarchy search finds: the class's own, then its
 *       interfaces', then its superclass's.
 *   <li>Else if {@code error} is an {@link Iterable} (including {@code NonEmptyList}) or an array,
 *       and every element declares the same status by the two rules above, that status.
 *   <li>Otherwise none, and the handler falls back to its own resolution.
 * </ul>
 *
 * <p>Unlike headers, which accumulate across elements, a response has one status, so a collection
 * whose elements disagree, or which holds an element that declares nothing, declares nothing.
 */
@NullMarked
final class ErrorResponseStatus {

  /** States the valid range, for the messages that reject a status outside it. */
  static final String STATUS_RANGE = "a status code is a three-digit number from 100 to 999";

  private static final ClassValue<OptionalInt> ANNOTATED =
      new ClassValue<>() {
        @Override
        protected OptionalInt computeValue(Class<?> type) {
          ErrorStatus status = AnnotatedElementUtils.findMergedAnnotation(type, ErrorStatus.class);
          return status == null ? OptionalInt.empty() : OptionalInt.of(status.value());
        }
      };

  private ErrorResponseStatus() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns the status the error payload declares for itself.
   *
   * @param error the error payload (may be {@code null})
   * @return the declared status, or empty when the payload declares none
   * @throws IllegalStateException if a declared status is not from 100 to 999
   */
  static OptionalInt declaredBy(@Nullable Object error) {
    return declaredBy(error, error);
  }

  /**
   * Returns the status an error payload declares, reading its elements from a re-traversable copy.
   *
   * <p>A handler materialises a one-shot {@code Iterable} payload before it writes the body, and
   * the copy is an {@code ArrayList} that has lost the payload's own type. The payload's own
   * declaration is therefore read from {@code error}, which needs no iteration, and only the
   * elements are read from {@code elements}.
   *
   * @param error the error payload as the handler received it (may be {@code null})
   * @param elements the same payload, materialised so its elements can be read again
   * @return the declared status, or empty when the payload declares none
   * @throws IllegalStateException if a declared status is not from 100 to 999
   */
  static OptionalInt declaredBy(@Nullable Object error, @Nullable Object elements) {
    if (error == null) {
      return OptionalInt.empty();
    }
    OptionalInt own = ownDeclaration(error);
    if (own.isPresent()) {
      return own;
    }
    // Iterable also covers NonEmptyList, which is Iterable but not a Collection
    if (elements instanceof Iterable<?> iterable) {
      return agreedBy(iterable);
    }
    if (elements instanceof Object[] array) {
      return agreedBy(Arrays.asList(array));
    }
    return OptionalInt.empty();
  }

  /**
   * Returns the status a type declares for itself, by the rules {@link #declaredBy(Object)} reads
   * off a value: a carrier type lets each value choose, and otherwise {@link
   * ErrorStatus @ErrorStatus} on the type or a supertype fixes it.
   *
   * @param type the error type
   * @return the declared status, or empty when the type declares none
   * @throws IllegalStateException if {@code @ErrorStatus} declares a status that is not from 100 to
   *     999
   */
  static Optional<ErrorTypeStatus> declaredByType(Class<?> type) {
    if (HttpStatusCarrier.class.isAssignableFrom(type)) {
      return Optional.of(ErrorTypeStatus.byValue("HttpStatusCarrier.httpStatus()"));
    }
    OptionalInt annotated = ANNOTATED.get(type);
    return annotated.isPresent()
        ? Optional.of(
            ErrorTypeStatus.fixed(
                checkedForType(annotated.getAsInt(), "@ErrorStatus", type.getName())))
        : Optional.empty();
  }

  /**
   * Returns {@code status} when it is a valid status code.
   *
   * @param status the status to check
   * @param source what gave the status, for the message
   * @param error the error the status was given for, named in the message
   * @return {@code status}
   * @throws IllegalStateException if {@code status} is not from 100 to 999
   */
  static int checked(int status, String source, Object error) {
    return checkedForType(status, source, error.getClass().getName());
  }

  /**
   * Returns {@code status} when it is a valid status code, naming the error type when it is not.
   *
   * @param status the status to check
   * @param source what gave the status, for the message
   * @param errorType the name of the error type the status was given for
   * @return {@code status}
   * @throws IllegalStateException if {@code status} is not from 100 to 999
   */
  static int checkedForType(int status, String source, String errorType) {
    if (!isStatusCode(status)) {
      throw new IllegalStateException(
          source + " gives " + errorType + " the HTTP status " + status + ", but " + STATUS_RANGE);
    }
    return status;
  }

  /**
   * Returns whether {@code status} is a three-digit status code.
   *
   * @param status the status to test
   * @return whether it is from 100 to 999
   */
  static boolean isStatusCode(int status) {
    return status >= 100 && status <= 999;
  }

  private static OptionalInt ownDeclaration(Object error) {
    OptionalInt declared = rawDeclaration(error);
    return declared.isPresent()
        ? OptionalInt.of(checked(declared.getAsInt(), sourceOf(error), error))
        : declared;
  }

  /**
   * Returns the status every element declares, when they all declare the same one. Each element's
   * status is read unchecked, and only the agreed status is range-checked, so whether a collection
   * fails does not depend on the order of its elements.
   */
  private static OptionalInt agreedBy(Iterable<?> elements) {
    OptionalInt agreed = OptionalInt.empty();
    @Nullable Object first = null;
    for (Object element : elements) {
      if (element == null) {
        return OptionalInt.empty();
      }
      OptionalInt declared = rawDeclaration(element);
      if (declared.isEmpty() || (agreed.isPresent() && agreed.getAsInt() != declared.getAsInt())) {
        return OptionalInt.empty();
      }
      if (first == null) {
        first = element;
      }
      agreed = declared;
    }
    return first == null
        ? agreed
        : OptionalInt.of(checked(agreed.getAsInt(), sourceOf(first), first));
  }

  private static OptionalInt rawDeclaration(Object error) {
    return error instanceof HttpStatusCarrier carrier
        ? OptionalInt.of(carrier.httpStatus())
        : ANNOTATED.get(error.getClass());
  }

  private static String sourceOf(Object error) {
    return error instanceof HttpStatusCarrier ? "HttpStatusCarrier.httpStatus()" : "@ErrorStatus";
  }
}
