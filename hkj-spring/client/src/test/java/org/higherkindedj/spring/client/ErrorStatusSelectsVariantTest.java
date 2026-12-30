// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpStatusCarrier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatusCode;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.deser.std.StdDeserializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

@DisplayName("@ErrorStatus selects the variant a status decodes into")
class ErrorStatusSelectsVariantTest {

  private static final String BODY = "{\"email\":\"x\"}";

  private static final JsonMapper MAPPER = JsonMapper.builder().build();

  private static <E> E decode(ResponseErrorDecoder<E> decoder, int status, String body) {
    return decoder.decode(new ClientErrorResponse(HttpStatusCode.valueOf(status), body, null));
  }

  private static <E> E decode(Class<E> declared, int status) {
    return decode(new JsonResponseErrorDecoderFactory(MAPPER).create(declared), status, BODY);
  }

  private static void assertDeclaredType(Class<?> declared, int status) {
    assertThatThrownBy(() -> decode(declared, status))
        .isInstanceOf(ResponseErrorDecodeException.class)
        .hasStackTraceContaining("Cannot construct instance of `" + declared.getName() + "`");
  }

  sealed interface SignUp {
    @ErrorStatus(409)
    record Taken(String email) implements SignUp {}

    @ErrorStatus(404)
    record Missing(String email) implements SignUp {}
  }

  @Nested
  @DisplayName("a status one variant declares")
  class OneVariant {

    sealed interface Deep {
      sealed interface Inner extends Deep {}

      @ErrorStatus(409)
      record Taken(String email) implements Inner {}

      record Other(String email) implements Deep {}
    }

    @Retention(RetentionPolicy.RUNTIME)
    @ErrorStatus(409)
    @interface Conflict {}

    sealed interface Composed {
      @Conflict
      record Taken(String email) implements Composed {}

      record Other(String email) implements Composed {}
    }

    @ErrorStatus(409)
    interface Clash {}

    sealed interface FromInterface {
      record Taken(String email) implements FromInterface, Clash {}

      record Other(String email) implements FromInterface {}
    }

    sealed interface OnSubInterfaceOfOne {
      @ErrorStatus(409)
      sealed interface Inner extends OnSubInterfaceOfOne {}

      record Taken(String email) implements Inner {}
    }

    sealed interface TwoWays {
      sealed interface Left extends TwoWays {}

      sealed interface Right extends TwoWays {}

      @ErrorStatus(409)
      record Taken(String email) implements Left, Right {}
    }

    sealed interface WithEnum {
      @ErrorStatus(409)
      enum Reason implements WithEnum {
        TAKEN {
          @Override
          String text() {
            return "taken";
          }
        },
        RESERVED {
          @Override
          String text() {
            return "reserved";
          }
        };

        abstract String text();
      }
    }

    @Test
    @DisplayName("decodes into that variant, and any other status into the declared type")
    void selectsTheVariant() {
      assertThat(decode(SignUp.class, 409)).isEqualTo(new SignUp.Taken("x"));
      assertThat(decode(SignUp.class, 404)).isEqualTo(new SignUp.Missing("x"));
      assertDeclaredType(SignUp.class, 500);
    }

    @Test
    @DisplayName("is found on a variant of a sealed sub-interface")
    void nested() {
      assertThat(decode(Deep.class, 409)).isEqualTo(new Deep.Taken("x"));
    }

    @Test
    @DisplayName("is found through a meta-annotation")
    void metaAnnotation() {
      assertThat(decode(Composed.class, 409)).isEqualTo(new Composed.Taken("x"));
    }

    @Test
    @DisplayName("is found on an interface the variant implements")
    void onAnInterface() {
      assertThat(decode(FromInterface.class, 409)).isEqualTo(new FromInterface.Taken("x"));
    }

    @Test
    @DisplayName("is found on a sealed sub-interface that permits only that variant")
    void onASubInterfaceOfOne() {
      assertThat(decode(OnSubInterfaceOfOne.class, 409))
          .isEqualTo(new OnSubInterfaceOfOne.Taken("x"));
    }

    @Test
    @DisplayName("counts a variant that two sub-interfaces permit once")
    void permittedTwice() {
      assertThat(decode(TwoWays.class, 409)).isEqualTo(new TwoWays.Taken("x"));
    }

    @Test
    @DisplayName("counts an enum once, though a constant with a body makes it sealed")
    void enumWithConstantBodies() {
      ResponseErrorDecoder<WithEnum> decoder =
          new JsonResponseErrorDecoderFactory(MAPPER).create(WithEnum.class);

      assertThat(decode(decoder, 409, "\"TAKEN\"")).isEqualTo(WithEnum.Reason.TAKEN);
    }
  }

  @Nested
  @DisplayName("a status two variants declare")
  class Shared {

    sealed interface TwoRecords {
      @ErrorStatus(409)
      record A(String email) implements TwoRecords {}

      @ErrorStatus(409)
      record B(String email) implements TwoRecords {}
    }

    sealed interface OnSubInterface {
      @ErrorStatus(409)
      sealed interface Inner extends OnSubInterface {}

      record A(String email) implements Inner {}

      record B(String email) implements Inner {}
    }

    sealed interface OnConcreteClass {
      @ErrorStatus(409)
      sealed class Taken implements OnConcreteClass {
        public String email;
      }

      final class TakenByAdmin extends Taken {}
    }

    @ErrorStatus(422)
    sealed interface OnDeclaredType {
      record A(String email) implements OnDeclaredType {}

      record B(String email) implements OnDeclaredType {}

      @ErrorStatus(404)
      record Missing(String email) implements OnDeclaredType {}
    }

    sealed interface WithOpen {
      @ErrorStatus(409)
      non-sealed interface Open extends WithOpen {}

      @ErrorStatus(409)
      record Taken(String email) implements WithOpen {}

      @ErrorStatus(404)
      record Missing(String email) implements WithOpen {}
    }

    @Test
    @DisplayName("decodes into the declared type")
    void declaredType() {
      assertDeclaredType(TwoRecords.class, 409);
      assertDeclaredType(OnSubInterface.class, 409);
      assertDeclaredType(OnConcreteClass.class, 409);
      assertDeclaredType(OnDeclaredType.class, 422);
    }

    @Test
    @DisplayName("leaves the status only one variant declares to that variant")
    void theOtherStatusStillSelects() {
      assertThat(decode(OnDeclaredType.class, 404)).isEqualTo(new OnDeclaredType.Missing("x"));
    }

    @Test
    @DisplayName("is shared with a non-sealed abstract variant too")
    void nonSealedAbstractVariantCounts() {
      assertDeclaredType(WithOpen.class, 409);
      assertThat(decode(WithOpen.class, 404)).isEqualTo(new WithOpen.Missing("x"));
    }
  }

  @Nested
  @DisplayName("a variant that is never selected")
  class NotSelected {

    sealed interface OnlyOpen {
      @ErrorStatus(409)
      abstract non-sealed class Open implements OnlyOpen {}

      record Other(String email) implements OnlyOpen {}
    }

    sealed interface WithCarrier {
      @ErrorStatus(409)
      record Carrier(String email) implements WithCarrier, HttpStatusCarrier {
        @Override
        public int httpStatus() {
          return 404;
        }
      }

      @ErrorStatus(422)
      record First(String email) implements WithCarrier, HttpStatusCarrier {
        @Override
        public int httpStatus() {
          return 404;
        }
      }

      @ErrorStatus(422)
      record Invalid(String email) implements WithCarrier {}
    }

    static class Open {
      public String email;
    }

    @ErrorStatus(409)
    static class Closed extends Open {}

    @Test
    @DisplayName("a non-sealed abstract one, which Jackson cannot build")
    void nonSealedAbstract() {
      assertDeclaredType(OnlyOpen.class, 409);
    }

    @Test
    @DisplayName("one that carries its status in its value, which does not share it either")
    void carrier() {
      assertDeclaredType(WithCarrier.class, 409);
      assertThat(decode(WithCarrier.class, 422)).isEqualTo(new WithCarrier.Invalid("x"));
    }

    @Test
    @DisplayName("a subclass of a declared type that is not sealed")
    void declaredTypeNotSealed() {
      assertThat(decode(Open.class, 409)).isExactlyInstanceOf(Open.class);
    }
  }

  @Nested
  @DisplayName("an explicit choice wins over the variant")
  class Explicit {

    private final JsonResponseErrorDecoderFactory mapped =
        new JsonResponseErrorDecoderFactory(MAPPER, Map.of(409, SignUp.Missing.class));

    @Test
    @DisplayName("a configured mapping, for its own status only")
    void mapping() {
      ResponseErrorDecoder<SignUp> decoder = mapped.create(SignUp.class);

      assertThat(decode(decoder, 409, BODY)).isEqualTo(new SignUp.Missing("x"));
      assertThat(decode(decoder, 404, BODY)).isEqualTo(new SignUp.Missing("x"));
    }

    @Test
    @DisplayName("but not a mapping to another method's error type")
    void mappingToAnotherType() {
      ResponseErrorDecoder<SignUp> decoder =
          new JsonResponseErrorDecoderFactory(MAPPER, Map.of(409, String.class))
              .create(SignUp.class);

      assertThat(decode(decoder, 409, BODY)).isEqualTo(new SignUp.Taken("x"));
    }

    @Test
    @DisplayName("an @OnStatus override")
    void onStatus() {
      ResponseErrorDecoder<SignUp> decoder =
          ResponseErrorDecoders.forDefault(
                  new JsonResponseErrorDecoderFactory(MAPPER), SignUp.class)
              .on(409, SignUp.Missing.class)
              .build();

      assertThat(decode(decoder, 409, BODY)).isEqualTo(new SignUp.Missing("x"));
      assertThat(decode(decoder, 404, BODY)).isEqualTo(new SignUp.Missing("x"));
    }

    @Test
    @DisplayName("plain(), which reads exactly the type it is given")
    void plain() {
      ResponseErrorDecoder<SignUp> plain =
          new JsonResponseErrorDecoderFactory(MAPPER).plain(SignUp.class);

      assertThatThrownBy(() -> decode(plain, 409, BODY))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }
  }

  @Nested
  @DisplayName("a declared type the mapper can read keeps today's result")
  class ReadableDeclaredType {

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
      @JsonSubTypes.Type(value = Typed.Taken.class, name = "taken"),
      @JsonSubTypes.Type(value = Typed.Missing.class, name = "missing")
    })
    sealed interface Typed {
      @ErrorStatus(409)
      record Taken(String email) implements Typed {}

      @ErrorStatus(404)
      record Missing(String email) implements Typed {}
    }

    /** Reads a body with a {@code gone} property as Missing, whatever its status. */
    static class SignUpDeserializer extends StdDeserializer<SignUp> {
      SignUpDeserializer() {
        super(SignUp.class);
      }

      @Override
      public SignUp deserialize(JsonParser parser, DeserializationContext context) {
        JsonNode node = context.readTree(parser);
        String email = node.get("email").asString();
        return node.has("gone") ? new SignUp.Missing(email) : new SignUp.Taken(email);
      }
    }

    static sealed class Concrete {
      public String email;

      @ErrorStatus(409)
      static final class Taken extends Concrete {}
    }

    @Test
    @DisplayName("type information: the body names a variant other than the status's")
    void typeInformation() {
      ResponseErrorDecoder<Typed> decoder =
          new JsonResponseErrorDecoderFactory(MAPPER).create(Typed.class);

      assertThat(decode(decoder, 409, "{\"type\":\"missing\",\"email\":\"x\"}"))
          .isEqualTo(new Typed.Missing("x"));
    }

    @Test
    @DisplayName("a registered deserialiser: it reads a variant other than the status's")
    void registeredDeserialiser() {
      JsonMapper mapper =
          JsonMapper.builder()
              .addModule(new SimpleModule().addDeserializer(SignUp.class, new SignUpDeserializer()))
              .build();
      ResponseErrorDecoder<SignUp> decoder =
          new JsonResponseErrorDecoderFactory(mapper).create(SignUp.class);

      assertThat(decode(decoder, 409, "{\"email\":\"x\",\"gone\":true}"))
          .isEqualTo(new SignUp.Missing("x"));
    }

    @Test
    @DisplayName("a concrete sealed class: the class itself")
    void concreteSealedClass() {
      assertThat(decode(Concrete.class, 409)).isExactlyInstanceOf(Concrete.class);
    }
  }

  @Nested
  @DisplayName("a declared type whose deserialiser cannot be built")
  class Unbuildable {

    @JsonTypeInfo(use = JsonTypeInfo.Id.CUSTOM)
    sealed interface NoResolver {
      @ErrorStatus(409)
      @JsonTypeInfo(use = JsonTypeInfo.Id.NONE)
      record Taken(String email) implements NoResolver {}
    }

    @Test
    @DisplayName("fails when a response is decoded, not when the client is built")
    void failsOnDecode() {
      ResponseErrorDecoder<NoResolver> decoder =
          new JsonResponseErrorDecoderFactory(MAPPER).create(NoResolver.class);

      assertThatThrownBy(() -> decode(decoder, 409, BODY))
          .isInstanceOf(ResponseErrorDecodeException.class);
    }
  }

  @Test
  @DisplayName("the utility class cannot be instantiated")
  void cannotInstantiate() throws NoSuchMethodException {
    Constructor<ErrorStatusVariants> ctor = ErrorStatusVariants.class.getDeclaredConstructor();
    ctor.setAccessible(true);
    assertThatThrownBy(ctor::newInstance)
        .isInstanceOf(InvocationTargetException.class)
        .hasCauseInstanceOf(UnsupportedOperationException.class);
  }
}
