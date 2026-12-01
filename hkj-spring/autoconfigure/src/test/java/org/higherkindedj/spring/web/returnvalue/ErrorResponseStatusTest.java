// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("ErrorResponseStatus")
class ErrorResponseStatusTest {

  record Rejected(int httpStatus) implements HttpStatusCarrier {}

  @ErrorStatus(409)
  record AlreadyEnrolled(String userId) {}

  /** One annotation on a sealed sub-interface covers every variant it permits. */
  @ErrorStatus(409)
  sealed interface Conflict permits Duplicate, Gone {}

  record Duplicate(String key) implements Conflict {}

  /** A variant's own annotation wins over its interface's. */
  @ErrorStatus(410)
  record Gone(String key) implements Conflict {}

  /** A carrier's value wins over an annotation on the same type. */
  @ErrorStatus(400)
  record CarriedAndAnnotated(int httpStatus) implements HttpStatusCarrier {}

  @Target(ElementType.TYPE)
  @Retention(RetentionPolicy.RUNTIME)
  @ErrorStatus(429)
  @interface Throttled {}

  @Throttled
  record Slow(int retryAfterSeconds) {}

  record Plain(String detail) {}

  /** An exception hierarchy: the subclass inherits its superclass's status. */
  @ErrorStatus(409)
  static class ConflictException extends RuntimeException {}

  static class EmailTakenException extends ConflictException {}

  @ErrorStatus(400)
  interface BadRequest {}

  /** An interface's annotation is found before the superclass's, as Spring finds them. */
  static class AmbiguousException extends ConflictException implements BadRequest {}

  @ErrorStatus(42)
  record BadlyAnnotated() {}

  /** A collection that declares its own status, which wins over its elements'. */
  record Batch(List<Object> items) implements Iterable<Object>, HttpStatusCarrier {
    @Override
    public Iterator<Object> iterator() {
      return items.iterator();
    }

    @Override
    public int httpStatus() {
      return 207;
    }
  }

  @Nested
  @DisplayName("A single value")
  class SingleValue {

    @Test
    @DisplayName("Declares nothing when the error is null")
    void nullDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(null)).isEmpty();
    }

    @Test
    @DisplayName("Declares nothing with no carrier and no annotation")
    void plainDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(new Plain("x"))).isEmpty();
    }

    @Test
    @DisplayName("An HttpStatusCarrier declares the status it carries")
    void carrierDeclaresItsStatus() {
      assertThat(ErrorResponseStatus.declaredBy(new Rejected(403))).hasValue(403);
      assertThat(ErrorResponseStatus.declaredBy(new Rejected(409))).hasValue(409);
    }

    @Test
    @DisplayName("@ErrorStatus on the class declares its value")
    void annotationDeclaresItsValue() {
      assertThat(ErrorResponseStatus.declaredBy(new AlreadyEnrolled("u-1"))).hasValue(409);
    }

    @Test
    @DisplayName("@ErrorStatus on a sealed sub-interface covers a variant it permits")
    void interfaceAnnotationCoversVariants() {
      assertThat(ErrorResponseStatus.declaredBy(new Duplicate("k"))).hasValue(409);
    }

    @Test
    @DisplayName("A variant's own @ErrorStatus wins over its interface's")
    void ownAnnotationWinsOverInterface() {
      assertThat(ErrorResponseStatus.declaredBy(new Gone("k"))).hasValue(410);
    }

    @Test
    @DisplayName("@ErrorStatus works as a meta-annotation")
    void composedAnnotationDeclares() {
      assertThat(ErrorResponseStatus.declaredBy(new Slow(30))).hasValue(429);
    }

    @Test
    @DisplayName("A subclass inherits its superclass's @ErrorStatus")
    void subclassInheritsSuperclassAnnotation() {
      assertThat(ErrorResponseStatus.declaredBy(new EmailTakenException())).hasValue(409);
    }

    @Test
    @DisplayName("An interface's @ErrorStatus is found before the superclass's")
    void interfaceAnnotationBeforeSuperclass() {
      assertThat(ErrorResponseStatus.declaredBy(new AmbiguousException())).hasValue(400);
    }

    @Test
    @DisplayName("A carrier's status wins over an annotation on the same type")
    void carrierWinsOverAnnotation() {
      assertThat(ErrorResponseStatus.declaredBy(new CarriedAndAnnotated(503))).hasValue(503);
    }
  }

  @Nested
  @DisplayName("A collection")
  class Collection {

    @Test
    @DisplayName("Takes the status every element declares when they agree")
    void unanimousElementsDeclare() {
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Duplicate("a"), new Rejected(409))))
          .hasValue(409);
    }

    @Test
    @DisplayName("Reads a NonEmptyList's elements")
    void nonEmptyListElementsDeclare() {
      assertThat(
              ErrorResponseStatus.declaredBy(
                  NonEmptyList.of(new AlreadyEnrolled("a"), new AlreadyEnrolled("b"))))
          .hasValue(409);
    }

    @Test
    @DisplayName("Reads an array's elements")
    void arrayElementsDeclare() {
      assertThat(ErrorResponseStatus.declaredBy(new Object[] {new Slow(1), new Rejected(429)}))
          .hasValue(429);
    }

    @Test
    @DisplayName("Declares nothing when two elements disagree")
    void disagreementDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Duplicate("a"), new Gone("b"))))
          .isEmpty();
    }

    @Test
    @DisplayName("Declares nothing when one element declares nothing")
    void undeclaredElementDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Duplicate("a"), new Plain("b"))))
          .isEmpty();
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Plain("a"), new Duplicate("b"))))
          .isEmpty();
    }

    @Test
    @DisplayName("Declares nothing when an element is null")
    void nullElementDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(Arrays.asList(new Duplicate("a"), null))).isEmpty();
    }

    @Test
    @DisplayName("Declares nothing when empty")
    void emptyDeclaresNothing() {
      assertThat(ErrorResponseStatus.declaredBy(List.of())).isEmpty();
      assertThat(ErrorResponseStatus.declaredBy(new Object[0])).isEmpty();
    }

    @Test
    @DisplayName("Reads the payload's own declaration from the original, not the copy")
    void ownDeclarationReadFromTheOriginal() {
      Batch batch = new Batch(List.of(new Duplicate("a")));
      List<Object> copy = List.copyOf(batch.items());

      assertThat(ErrorResponseStatus.declaredBy(batch, copy)).hasValue(207);
    }

    @Test
    @DisplayName("Reads the elements from the copy, never iterating the original")
    void elementsReadFromTheCopy() {
      Iterable<Object> exhausted =
          () -> {
            throw new AssertionError("the original was iterated");
          };
      List<Object> copy = List.of(new Gone("a"));

      assertThat(ErrorResponseStatus.declaredBy(exhausted, copy)).hasValue(410);
    }

    @Test
    @DisplayName("A collection's own declaration wins over its elements'")
    void ownDeclarationWinsOverElements() {
      assertThat(ErrorResponseStatus.declaredBy(new Batch(List.of(new Duplicate("a")))))
          .hasValue(207);
    }
  }

  @Nested
  @DisplayName("Status range")
  class StatusRange {

    @Test
    @DisplayName("Accepts the three-digit bounds 100 and 999")
    void acceptsBounds() {
      assertThat(ErrorResponseStatus.declaredBy(new Rejected(100))).hasValue(100);
      assertThat(ErrorResponseStatus.declaredBy(new Rejected(999))).hasValue(999);
    }

    @Test
    @DisplayName("A carrier status outside 100 to 999 fails, naming the type")
    void rejectsCarrierOutOfRange() {
      assertThatThrownBy(() -> ErrorResponseStatus.declaredBy(new Rejected(99)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "HttpStatusCarrier.httpStatus() gives "
                  + Rejected.class.getName()
                  + " the HTTP status 99, but "
                  + ErrorResponseStatus.STATUS_RANGE);
      assertThatThrownBy(() -> ErrorResponseStatus.declaredBy(new Rejected(1000)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("1000");
    }

    @Test
    @DisplayName("An @ErrorStatus outside 100 to 999 fails, naming the type")
    void rejectsAnnotationOutOfRange() {
      assertThatThrownBy(() -> ErrorResponseStatus.declaredBy(new BadlyAnnotated()))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(
              "@ErrorStatus gives "
                  + BadlyAnnotated.class.getName()
                  + " the HTTP status 42, but "
                  + ErrorResponseStatus.STATUS_RANGE);
    }

    @Test
    @DisplayName("An agreed element status outside 100 to 999 fails too")
    void rejectsElementOutOfRange() {
      assertThatThrownBy(() -> ErrorResponseStatus.declaredBy(List.of(new Rejected(0))))
          .isInstanceOf(IllegalStateException.class);
      assertThatThrownBy(
              () -> ErrorResponseStatus.declaredBy(List.of(new Rejected(42), new Rejected(42))))
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("An element status that decides nothing is not checked, whatever its position")
    void undecidingElementIsNotChecked() {
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Plain("a"), new Rejected(42))))
          .isEmpty();
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Rejected(42), new Plain("a"))))
          .isEmpty();
      assertThat(ErrorResponseStatus.declaredBy(List.of(new Rejected(42), new Rejected(409))))
          .isEmpty();
    }
  }

  @Test
  @DisplayName("Cannot be instantiated")
  void cannotBeInstantiated() throws Exception {
    Constructor<ErrorResponseStatus> constructor =
        ErrorResponseStatus.class.getDeclaredConstructor();
    constructor.setAccessible(true);

    assertThatThrownBy(constructor::newInstance)
        .isInstanceOf(InvocationTargetException.class)
        .hasCauseInstanceOf(UnsupportedOperationException.class);
  }
}
