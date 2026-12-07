// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.validation.BindingResult;
import org.springframework.validation.DirectFieldBindingResult;

@DisplayName("BindingResults: Spring errors as located FieldErrors")
class BindingResultsTest {

  record Signup(String name, String email) {}

  private static final Signup SIGNUP = new Signup("", "nope");

  private static BindingResult resultFor(Signup signup) {
    return new DirectFieldBindingResult(signup, "signup");
  }

  @Nested
  @DisplayName("toValidated")
  class ToValidated {

    @Test
    @DisplayName("is Valid with the bound object when there is no error")
    void valid() {
      assertThat(BindingResults.toValidated(SIGNUP, resultFor(SIGNUP)))
          .isEqualTo(Validated.valid(SIGNUP));
    }

    @Test
    @DisplayName("is Invalid with every error, sorted by path, when there are some")
    void invalid() {
      BindingResult result = resultFor(SIGNUP);
      result.rejectValue("name", "NotBlank", "must not be blank");
      result.reject("Unique", "is already registered");
      result.rejectValue("email", "Email", "must be a well-formed email address");

      Validated<NonEmptyList<FieldError>, Signup> validated =
          BindingResults.toValidated(SIGNUP, result);

      assertThat(validated)
          .isEqualTo(
              Validated.invalid(
                  NonEmptyList.of(
                      FieldError.of("is already registered"),
                      new FieldError(List.of("email"), "must be a well-formed email address"),
                      new FieldError(List.of("name"), "must not be blank"))));
    }

    @Test
    @DisplayName("is Invalid for a null object Spring could not construct, which has errors")
    void unconstructed() {
      BindingResult result = resultFor(SIGNUP);
      result.rejectValue("name", "NotBlank", "must not be blank");

      assertThat(BindingResults.<Signup>toValidated(null, result))
          .isEqualTo(
              Validated.invalid(
                  NonEmptyList.of(new FieldError(List.of("name"), "must not be blank"))));
    }

    @Test
    @DisplayName("refuses a null object with no errors, or a null result")
    void nulls() {
      assertThatThrownBy(() -> BindingResults.toValidated(null, resultFor(SIGNUP)))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("bound must not be null when errors holds no error");
      assertThatThrownBy(() -> BindingResults.toValidated(SIGNUP, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessage("errors must not be null");
    }
  }

  @Nested
  @DisplayName("Messages")
  class Messages {

    @Test
    @DisplayName("a value that could not be converted gets a message naming no Java type")
    void conversionFailure() {
      BindingResult result = resultFor(SIGNUP);
      result.addError(
          new org.springframework.validation.FieldError(
              "signup",
              "age",
              "abc",
              true,
              new String[] {"typeMismatch.signup.age", TypeMismatchException.ERROR_CODE},
              null,
              "Failed to convert property value of type 'java.lang.String' to required type"
                  + " 'int'"));

      assertThat(BindingResults.fieldErrors(result))
          .containsExactly(new FieldError(List.of("age"), BindingResults.CONVERSION_MESSAGE));
    }

    @Test
    @DisplayName("a missing required field keeps its own message, as it converted nothing")
    void requiredField() {
      BindingResult result = resultFor(SIGNUP);
      result.addError(
          new org.springframework.validation.FieldError(
              "signup",
              "name",
              "",
              true,
              new String[] {"required.signup.name", "required"},
              null,
              "Field 'name' is required"));

      assertThat(BindingResults.fieldErrors(result))
          .containsExactly(new FieldError(List.of("name"), "Field 'name' is required"));
    }

    @Test
    @DisplayName("an error with no default message is reported by its most specific code")
    void code() {
      BindingResult result = resultFor(SIGNUP);
      result.rejectValue("name", "name.required");

      assertThat(BindingResults.fieldErrors(result))
          .containsExactly(new FieldError(List.of("name"), "name.required.signup.name"));
    }

    @Test
    @DisplayName("an error with neither a message nor a code says it is invalid")
    void neither() {
      assertThat(BindingResults.messageOf(new DefaultMessageSourceResolvable(new String[0], " ")))
          .isEqualTo(BindingResults.FALLBACK_MESSAGE);
      assertThat(BindingResults.messageOf(new DefaultMessageSourceResolvable((String[]) null)))
          .isEqualTo(BindingResults.FALLBACK_MESSAGE);
    }
  }

  @Nested
  @DisplayName("Order")
  class Order {

    @Test
    @DisplayName("puts the object first, then sorts by segment, an index as a number")
    void byPath() {
      List<FieldError> unsorted =
          List.of(
              new FieldError(List.of("lines", "10", "price"), "b"),
              new FieldError(List.of("lines", "2", "price"), "a"),
              new FieldError(List.of("lines", "2"), "a"),
              new FieldError(List.of("email"), "z"),
              new FieldError(List.of("email"), "y"),
              new FieldError(List.of("lines", "02"), "a"),
              new FieldError(List.of("lines", "x"), "a"),
              FieldError.of("whole"));

      assertThat(unsorted.stream().sorted(BindingResults.BY_PATH).toList())
          .extracting(error -> error.pathString() + ":" + error.message())
          .containsExactly(
              ":whole",
              "email:y",
              "email:z",
              "lines.2:a",
              "lines.2.price:a",
              "lines.10.price:b",
              "lines.02:a",
              "lines.x:a");
    }

    @Test
    @DisplayName("is one order whatever the input order, indexes before names")
    void transitive() {
      List<FieldError> keys = new ArrayList<>();
      for (int i = 0; i < 200; i++) {
        keys.add(new FieldError(List.of("m", Integer.toString(i)), "x"));
        keys.add(new FieldError(List.of("m", i + "a"), "x"));
      }
      List<FieldError> expected = keys.stream().sorted(BindingResults.BY_PATH).toList();
      Random random = new Random(801);

      for (int round = 0; round < 50; round++) {
        Collections.shuffle(keys, random);
        assertThat(keys.stream().sorted(BindingResults.BY_PATH).toList()).isEqualTo(expected);
      }
      assertThat(
              BindingResults.BY_PATH.compare(
                  new FieldError(List.of("m", "10"), "x"), new FieldError(List.of("m", "1a"), "x")))
          .isNegative();
      assertThat(
              BindingResults.BY_PATH.compare(
                  new FieldError(List.of("m", "1a"), "x"), new FieldError(List.of("m", "9"), "x")))
          .isPositive();
    }
  }

  @Nested
  @DisplayName("Paths")
  class Paths {

    @Test
    @DisplayName("split a Spring property path into the segments a mapper reports")
    void segments() {
      assertThat(BindingResults.segments("name")).containsExactly("name");
      assertThat(BindingResults.segments("address.zip")).containsExactly("address", "zip");
      assertThat(BindingResults.segments("lines[1].price")).containsExactly("lines", "1", "price");
      assertThat(BindingResults.segments("matrix[0][2]")).containsExactly("matrix", "0", "2");
      assertThat(BindingResults.segments("attributes['a.b'].email"))
          .containsExactly("attributes", "a.b", "email");
      assertThat(BindingResults.segments("attributes[\"key\"]"))
          .containsExactly("attributes", "key");
      assertThat(BindingResults.segments("attributes['x\"]")).containsExactly("attributes", "'x\"");
      assertThat(BindingResults.segments("attributes['a]b'].name"))
          .containsExactly("attributes", "a]b", "name");
      assertThat(BindingResults.segments("attributes[a[0]b].name"))
          .containsExactly("attributes", "a[0]b", "name");
      assertThat(BindingResults.segments("broken[1")).containsExactly("broken[1");
      assertThat(BindingResults.segments("broken[a[0]")).containsExactly("broken[a", "0");
      assertThat(BindingResults.segments("a..b")).containsExactly("a", "b");
    }

    @Test
    @DisplayName("an empty path is an object-level error")
    void empty() {
      assertThat(BindingResults.segments("")).isEmpty();
    }
  }
}
