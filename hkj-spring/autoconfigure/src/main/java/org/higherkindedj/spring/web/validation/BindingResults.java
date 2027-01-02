// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.validation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.InvalidPropertyException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.validation.BindingResult;
import org.springframework.validation.Errors;
import org.springframework.validation.ObjectError;

/**
 * Bridges Spring's binding and validation results into HKJ's located {@link FieldError}s, so a
 * handler that binds a form or a body with {@code @Valid} can carry on along the railway.
 *
 * <p>A handler that declares a {@link BindingResult} after its {@code @Valid} parameter receives
 * the failures instead of Spring throwing them, and turns them into a {@link Validated}:
 *
 * <pre>{@code
 * @PostMapping("/orders")
 * public Validated<NonEmptyList<FieldError>, Order> place(
 *     @Valid @RequestBody OrderRequest request, BindingResult result) {
 *   return BindingResults.toValidated(request, result).map(orders::place);
 * }
 * }</pre>
 *
 * <p>Each Spring error becomes one {@code FieldError}, and the errors are sorted by path, as {@link
 * #BY_PATH} orders them. Bean Validation reports its failures in no fixed order, so without the
 * sort the same request could get its errors in a different order each time:
 *
 * <ul>
 *   <li>The path is the field's, split into segments: {@code address.zip} becomes {@code
 *       ["address", "zip"]}, and an index or key in brackets becomes a segment of its own, so
 *       {@code lines[1].price} becomes {@code ["lines", "1", "price"]}, the path a mapper's {@code
 *       parse} reports. An error about the whole object, such as a class-level constraint, has an
 *       empty path.
 *   <li>The message is the error's default message, which for a Bean Validation constraint is the
 *       interpolated text, such as {@code "must not be blank"}. A value that could not be converted
 *       to the field's type, such as {@code "abc"} for an {@code int} field of a form, is reported
 *       as {@value #CONVERSION_MESSAGE} rather than with Spring's conversion message, which names
 *       Java types. An error with no default message is reported by its most specific code.
 * </ul>
 *
 * <p>The same conversion writes the 422 that the starter's bean validation bridge sends when a
 * {@code @Valid} parameter fails without a {@code BindingResult} beside it, so the two routes agree
 * on paths and messages.
 *
 * <p>{@link #reject} goes the other way. It puts a mapper's {@code FieldError}s into the {@code
 * BindingResult} Spring made for a form, so a template shows each beside its field, as it shows
 * Spring's own errors.
 *
 * @see FieldError
 */
@NullMarked
public final class BindingResults {

  /** The message for a value that could not be converted to its field's type. */
  public static final String CONVERSION_MESSAGE = "could not be converted to the expected type";

  /**
   * The code {@link #reject} gives every error. An application's {@code MessageCodesResolver}
   * builds codes from it, such as {@code invalid.booking.email}, so a {@code messages.properties}
   * entry can replace the message for one path.
   */
  public static final String ERROR_CODE = "invalid";

  /** The message for an error that has neither a default message nor a code. */
  static final String FALLBACK_MESSAGE = "is invalid";

  /**
   * The order the errors are given in: an error about the whole object first, then by path, one
   * segment at a time, and by message where two paths are equal. At each segment an index comes
   * before a name; indexes are in number order ({@code lines.2} before {@code lines.10}) and names
   * in alphabetical order.
   */
  public static final Comparator<FieldError> BY_PATH =
      Comparator.comparing(FieldError::path, BindingResults::comparePaths)
          .thenComparing(FieldError::message);

  private BindingResults() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns {@code bound} as {@code Valid} when {@code errors} holds no error, or every error as a
   * located {@link FieldError} when it holds some.
   *
   * <p>Spring hands a handler a {@code null} object when it could not construct it, such as a
   * record whose constructor refused the values it was given, and the result then holds errors, so
   * a {@code null} {@code bound} is accepted and the result is {@code Invalid}. Spring also hands
   * over {@code null} with no errors, for an empty body bound to {@code @RequestBody(required =
   * false)}; check for that before calling, since there is nothing to be valid.
   *
   * @param bound the object Spring bound and validated; {@code null} only when {@code errors} holds
   *     an error
   * @param errors the binding and validation result for {@code bound}; must not be null
   * @param <T> the type of the bound object
   * @return {@code Valid(bound)}, or {@code Invalid} with one {@code FieldError} per Spring error,
   *     sorted {@link #BY_PATH by path}
   * @throws NullPointerException if {@code errors} is null, or {@code bound} is null while {@code
   *     errors} holds no error
   */
  public static <T> Validated<NonEmptyList<FieldError>, T> toValidated(
      @Nullable T bound, Errors errors) {
    return NonEmptyList.fromList(fieldErrors(errors))
        .fold(
            () ->
                Validated.valid(
                    Objects.requireNonNull(
                        bound, "bound must not be null when errors holds no error")),
            Validated::invalid);
  }

  /**
   * Returns every error in {@code errors} as a located {@link FieldError}, sorted {@link #BY_PATH
   * by path}.
   *
   * @param errors the binding and validation result; must not be null
   * @return the errors, unmodifiable; empty when there are none
   * @throws NullPointerException if {@code errors} is null
   */
  public static List<FieldError> fieldErrors(Errors errors) {
    Objects.requireNonNull(errors, "errors must not be null");
    return located(List.of(), errors);
  }

  /**
   * Puts every error into {@code result}, the reverse of {@link #toValidated}, so a template shows
   * each beside its field: Thymeleaf's {@code th:errors}, JSP's {@code <form:errors>} and
   * FreeMarker's {@code spring.ftl} all read the {@code BindingResult}. A form handler calls it
   * inside {@code mapLeft}, which is why it returns the errors it was given:
   *
   * <pre>{@code
   * @PostMapping("/bookings")
   * public Either<FormRejected, String> book(
   *     @ModelAttribute("booking") BookingForm form, BindingResult result) {
   *   return Bookings.parse(form)
   *       .toEither()
   *       .mapLeft(errors -> new FormRejected(BindingResults.reject(result, errors), "bookings"))
   *       .map(booking -> "redirect:/bookings/done");
   * }
   * }</pre>
   *
   * <ul>
   *   <li>A path is written as Spring writes one: an index in brackets, a key of a {@code Map} in
   *       brackets, and any other segment after a dot. {@code ["guests", "0", "email"]} becomes
   *       {@code guests[0].email}, and {@code ["notes", "diet"]} becomes {@code notes[diet]} when
   *       {@code notes} is a {@code Map}.
   *   <li>An error with an empty path is about the whole object, and becomes a global error.
   *   <li>An error at a path the object does not have, such as a domain rule reported at a path of
   *       the domain type, becomes a global error too, its message after its path: {@code "seats:
   *       only 2 seats are left"}. Spring refuses a field it cannot read.
   *   <li>Each error is rejected with the code {@value #ERROR_CODE} and its message as the default,
   *       so a {@code messages.properties} entry such as {@code invalid.booking.email} replaces the
   *       message for that path. A {@code FieldError} has no code of its own, so a message can be
   *       replaced by path, not by which check failed.
   *   <li>An error {@code result} already holds is not added again. A handler can go from {@link
   *       #toValidated} to a mapper's {@code parse} and reject the errors of whichever failed.
   * </ul>
   *
   * @param result the binding result of the object the errors are about, such as the {@code
   *     BindingResult} Spring made for a form's {@code @ModelAttribute}; must not be null
   * @param errors the errors, such as a mapper's {@code NonEmptyList<FieldError>}; must not be null
   * @param <E> the type of {@code errors}
   * @return {@code errors}, unchanged
   * @throws NullPointerException if {@code result} or {@code errors} is null
   */
  public static <E extends Iterable<FieldError>> E reject(Errors result, E errors) {
    Objects.requireNonNull(result, "result must not be null");
    Objects.requireNonNull(errors, "errors must not be null");
    List<FieldError> present = fieldErrors(result);
    for (FieldError error : errors) {
      if (present.contains(error)) {
        continue;
      }
      String field = propertyPath(result, error.path());
      if (field.isEmpty()) {
        result.reject(ERROR_CODE, error.message());
        continue;
      }
      try {
        result.rejectValue(field, ERROR_CODE, error.message());
      } catch (InvalidPropertyException notAField) {
        result.reject(ERROR_CODE, error.pathString() + ": " + error.message());
      }
    }
    return errors;
  }

  /**
   * Writes a path as Spring writes a property path: an index in brackets, a key of a {@code Map} in
   * brackets, and any other segment after a dot.
   *
   * @param result the binding result, which knows the type at each step of the path
   * @param path the segments, such as {@code ["notes", "diet"]}
   * @return the property path, such as {@code notes[diet]}; empty for an empty path
   */
  private static String propertyPath(Errors result, List<String> path) {
    StringBuilder field = new StringBuilder();
    for (String segment : path) {
      if (field.isEmpty()) {
        field.append(segment);
      } else if (isIndex(segment) || isMap(result.getFieldType(field.toString()))) {
        field.append('[').append(segment).append(']');
      } else {
        field.append('.').append(segment);
      }
    }
    return field.toString();
  }

  private static boolean isMap(@Nullable Class<?> type) {
    return type != null && Map.class.isAssignableFrom(type);
  }

  /**
   * Returns every error in {@code errors}, located under {@code prefix}.
   *
   * @param prefix the segments to put in front of each error's own path
   * @param errors the binding and validation result
   * @return the errors, unmodifiable
   */
  static List<FieldError> located(List<String> prefix, Errors errors) {
    List<FieldError> located = new ArrayList<>();
    for (ObjectError error : errors.getAllErrors()) {
      List<String> path = new ArrayList<>(prefix);
      if (error instanceof org.springframework.validation.FieldError fieldError) {
        path.addAll(segments(fieldError.getField()));
      }
      located.add(new FieldError(path, messageOf(error)));
    }
    located.sort(BY_PATH);
    return List.copyOf(located);
  }

  private static int comparePaths(List<String> left, List<String> right) {
    for (int i = 0; i < Math.min(left.size(), right.size()); i++) {
      int bySegment = compareSegments(left.get(i), right.get(i));
      if (bySegment != 0) {
        return bySegment;
      }
    }
    return Integer.compare(left.size(), right.size());
  }

  private static int compareSegments(String left, String right) {
    boolean leftIndex = isIndex(left);
    if (leftIndex != isIndex(right)) {
      // every index before every name, so the order is the same whatever the input order
      return leftIndex ? -1 : 1;
    }
    if (leftIndex) {
      // a longer index without leading zeros is the larger number, however long
      int byLength = Integer.compare(left.length(), right.length());
      return byLength != 0 ? byLength : left.compareTo(right);
    }
    return left.compareTo(right);
  }

  private static boolean isIndex(String segment) {
    return !segment.isEmpty()
        && (segment.equals("0") || segment.charAt(0) != '0')
        && segment.chars().allMatch(c -> c >= '0' && c <= '9');
  }

  /**
   * Splits a Spring property path into segments: a dot separates two, and a bracketed index or key
   * is a segment of its own, its quotes removed. A quoted key may hold any character, and a raw key
   * may hold balanced brackets.
   *
   * @param propertyPath the path, such as {@code lines[1].price} or {@code attributes['a.b']}
   * @return the segments, such as {@code ["lines", "1", "price"]}; empty for an empty path
   */
  static List<String> segments(String propertyPath) {
    List<String> segments = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    int i = 0;
    while (i < propertyPath.length()) {
      char c = propertyPath.charAt(i);
      int close = c == '[' ? closingBracket(propertyPath, i) : -1;
      if (c == '.') {
        addSegment(segments, current);
        i++;
      } else if (close > i) {
        addSegment(segments, current);
        segments.add(unquoted(propertyPath.substring(i + 1, close)));
        i = close + 1;
      } else {
        current.append(c);
        i++;
      }
    }
    addSegment(segments, current);
    return List.copyOf(segments);
  }

  /**
   * Returns where the key opened at {@code open} closes: after a quoted key's closing quote, which
   * may enclose any character, or else at the bracket that balances it, since Spring writes a raw
   * map key, brackets and all, between brackets.
   *
   * @param propertyPath the path
   * @param open the index of the opening bracket
   * @return the index of the closing bracket, or -1 when the key never closes
   */
  private static int closingBracket(String propertyPath, int open) {
    int start = open + 1;
    if (start < propertyPath.length()) {
      char quote = propertyPath.charAt(start);
      if (quote == '\'' || quote == '"') {
        int closingQuote = propertyPath.indexOf(quote + "]", start + 1);
        if (closingQuote >= 0) {
          return closingQuote + 1;
        }
      }
    }
    int depth = 0;
    for (int i = open; i < propertyPath.length(); i++) {
      char c = propertyPath.charAt(i);
      if (c == '[') {
        depth++;
      } else if (c == ']' && --depth == 0) {
        return i;
      }
    }
    return -1;
  }

  /**
   * Returns the client-facing message of one Spring error.
   *
   * @param error the error
   * @return its message: a fixed one for a conversion failure, else its default message, else its
   *     most specific code
   */
  static String messageOf(MessageSourceResolvable error) {
    if (isConversionFailure(error)) {
      return CONVERSION_MESSAGE;
    }
    String message = error.getDefaultMessage();
    if (message != null && !message.isBlank()) {
      return message;
    }
    String @Nullable [] codes = error.getCodes();
    return codes != null && codes.length > 0 ? codes[0] : FALLBACK_MESSAGE;
  }

  /**
   * Returns whether an error records a value that could not be converted to its field's type, which
   * Spring reports with the code {@value TypeMismatchException#ERROR_CODE}. A missing required
   * field and a setter that threw are binding failures too, and keep their own message.
   */
  private static boolean isConversionFailure(MessageSourceResolvable error) {
    String @Nullable [] codes = error.getCodes();
    return error instanceof org.springframework.validation.FieldError fieldError
        && fieldError.isBindingFailure()
        && codes != null
        && Arrays.asList(codes).contains(TypeMismatchException.ERROR_CODE);
  }

  private static void addSegment(List<String> segments, StringBuilder current) {
    if (!current.isEmpty()) {
      segments.add(current.toString());
      current.setLength(0);
    }
  }

  private static String unquoted(String key) {
    boolean quoted =
        key.length() >= 2
            && (key.charAt(0) == '\'' || key.charAt(0) == '"')
            && key.charAt(key.length() - 1) == key.charAt(0);
    return quoted ? key.substring(1, key.length() - 1) : key;
  }
}
