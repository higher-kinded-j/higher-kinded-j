// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;
import java.util.Map;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.support.ModelAndViewContainer;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("ErrorTypeStatus")
class ErrorTypeStatusTest {

  @ErrorStatus(409)
  record AlreadyEnrolled(String userId) {}

  /** One annotation on a sealed sub-interface covers every variant it permits. */
  @ErrorStatus(409)
  sealed interface Conflict permits Duplicate, Gone {}

  record Duplicate(String key) implements Conflict {}

  /** A variant's own annotation wins over its interface's. */
  @ErrorStatus(410)
  record Gone(String key) implements Conflict {}

  @Retention(RetentionPolicy.RUNTIME)
  @Target(ElementType.TYPE)
  @ErrorStatus(429)
  @interface Throttled {}

  @Throttled
  record Slow(int retryAfterSeconds) {}

  record Rejected(int httpStatus) implements HttpStatusCarrier {}

  /** A carrier's own status wins over an annotation on the same type. */
  @ErrorStatus(400)
  record CarriedAndAnnotated(int httpStatus) implements HttpStatusCarrier {}

  record Plain(String detail) {}

  record UserNotFoundError(String id) {}

  record Locked(String id) {}

  @ErrorStatus(42)
  record BadlyAnnotated() {}

  @Nested
  @DisplayName("Answers")
  class Answers {

    @Test
    @DisplayName("A fixed status is a three-digit code")
    void fixedIsAStatusCode() {
      assertThat(ErrorTypeStatus.fixed(100)).isEqualTo(new ErrorTypeStatus.Fixed(100));
      assertThat(ErrorTypeStatus.fixed(999)).isEqualTo(new ErrorTypeStatus.Fixed(999));
      assertThatThrownBy(() -> ErrorTypeStatus.fixed(99))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("A fixed status cannot be 99: " + ErrorResponseStatus.STATUS_RANGE);
      assertThatThrownBy(() -> ErrorTypeStatus.fixed(1000))
          .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("A status chosen by value names what chooses it")
    void byValueNamesItsSource() {
      assertThat(ErrorTypeStatus.byValue("a rule"))
          .isEqualTo(new ErrorTypeStatus.ByValue("a rule"));
      assertThatThrownBy(() -> ErrorTypeStatus.byValue(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("source must not be null");
    }
  }

  @Nested
  @DisplayName("declaredBy")
  class DeclaredBy {

    @Test
    @DisplayName("Reads @ErrorStatus on the type, its interface, or a meta-annotation")
    void readsTheAnnotation() {
      assertThat(ErrorTypeStatus.declaredBy(AlreadyEnrolled.class))
          .contains(ErrorTypeStatus.fixed(409));
      assertThat(ErrorTypeStatus.declaredBy(Duplicate.class)).contains(ErrorTypeStatus.fixed(409));
      assertThat(ErrorTypeStatus.declaredBy(Gone.class)).contains(ErrorTypeStatus.fixed(410));
      assertThat(ErrorTypeStatus.declaredBy(Slow.class)).contains(ErrorTypeStatus.fixed(429));
    }

    @Test
    @DisplayName("A carrier type lets each value choose, even with an annotation")
    void carrierChoosesByValue() {
      ErrorTypeStatus byCarrier = ErrorTypeStatus.byValue("HttpStatusCarrier.httpStatus()");

      assertThat(ErrorTypeStatus.declaredBy(Rejected.class)).contains(byCarrier);
      assertThat(ErrorTypeStatus.declaredBy(CarriedAndAnnotated.class)).contains(byCarrier);
    }

    @Test
    @DisplayName("A type that declares nothing gives nothing")
    void nothingDeclared() {
      assertThat(ErrorTypeStatus.declaredBy(Plain.class)).isEmpty();
      assertThat(ErrorTypeStatus.declaredBy(Object.class)).isEmpty();
    }

    @Test
    @DisplayName("A sealed type gives its own declaration, which a permitted subclass may override")
    void sealedTypeGivesItsOwn() {
      assertThat(ErrorTypeStatus.declaredBy(Conflict.class)).contains(ErrorTypeStatus.fixed(409));
      assertThat(ErrorTypeStatus.declaredBy(Gone.class)).contains(ErrorTypeStatus.fixed(410));
    }

    @Test
    @DisplayName("An @ErrorStatus outside 100 to 999 fails, naming the type, as a value would")
    void badAnnotationFails() {
      String message =
          "@ErrorStatus gives "
              + BadlyAnnotated.class.getName()
              + " the HTTP status 42, but "
              + ErrorResponseStatus.STATUS_RANGE;

      assertThatThrownBy(() -> ErrorTypeStatus.declaredBy(BadlyAnnotated.class))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(message);
      assertThatThrownBy(() -> ErrorResponseStatus.declaredBy(new BadlyAnnotated()))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage(message);
    }

    @Test
    @DisplayName("Rejects a null type")
    void rejectsNull() {
      assertThatThrownBy(() -> ErrorTypeStatus.declaredBy(null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("type must not be null");
    }
  }

  /**
   * The type answers exist so a document can say, before any request, what the handler writes. Each
   * fixture value is written by the real handler, and wherever its type's answer is fixed, the
   * status the handler writes must be that one.
   */
  @Nested
  @DisplayName("Agrees with the handler")
  class AgreesWithTheHandler {

    private static final int DEFAULT_STATUS = 500;

    private final ErrorStatusCodeStrategy rules =
        ErrorStatusResolver.firstOf(
                List.of(
                    ErrorStatusResolver.forType(Locked.class, 423),
                    ErrorStatusResolver.forType(Plain.class, p -> p.detail().length() + 420)))
            .orElse(new DefaultErrorStatusCodeStrategy(Map.of("Duplicate", 418, "Plain", 402)));

    private final EitherPathReturnValueHandler handler =
        new EitherPathReturnValueHandler(JsonMapper.builder().build(), DEFAULT_STATUS, rules);

    @Test
    @DisplayName("Every fixed answer is the status the handler writes")
    void fixedAnswersAgree() throws Exception {
      List<Object> errors =
          List.of(
              new AlreadyEnrolled("u"),
              new Duplicate("k"),
              new Gone("k"),
              new Slow(30),
              new Locked("l"),
              new UserNotFoundError("u"),
              "a bare message");
      for (Object error : errors) {
        ErrorTypeStatus answer = typeAnswer(error.getClass());

        assertThat(answer)
            .as(error.getClass().getSimpleName())
            .isInstanceOf(ErrorTypeStatus.Fixed.class);
        assertThat(written(error))
            .as(error.getClass().getSimpleName())
            .isEqualTo(((ErrorTypeStatus.Fixed) answer).status());
      }
    }

    @Test
    @DisplayName("A status chosen by value is not given as fixed")
    void byValueAnswers() {
      assertThat(typeAnswer(Rejected.class)).isInstanceOf(ErrorTypeStatus.ByValue.class);
      assertThat(typeAnswer(Plain.class)).isInstanceOf(ErrorTypeStatus.ByValue.class);
    }

    @Test
    @DisplayName("The handler writes what each value of a by-value type chooses")
    void byValueTypesVary() throws Exception {
      assertThat(written(new Rejected(403))).isEqualTo(403);
      assertThat(written(new Rejected(409))).isEqualTo(409);
      assertThat(written(new Plain("ab"))).isEqualTo(422);
      assertThat(written(new Plain("abcd"))).isEqualTo(424);
    }

    private ErrorTypeStatus typeAnswer(Class<?> type) {
      return ErrorTypeStatus.declaredBy(type)
          .orElseGet(() -> rules.statusCodeForType(type, DEFAULT_STATUS));
    }

    private int written(Object error) throws Exception {
      MockHttpServletResponse response = new MockHttpServletResponse();
      handler.handleReturnValue(
          Either.left(error),
          new MethodParameter(
              AgreesWithTheHandler.class.getDeclaredMethod("written", Object.class), -1),
          new ModelAndViewContainer(),
          new ServletWebRequest(new MockHttpServletRequest(), response));
      return response.getStatus();
    }
  }
}
