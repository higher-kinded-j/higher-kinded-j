// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("GenerationContext")
class GenerationContextTest {

  /** Element utilities nothing here reads: the context is refused before it could. */
  private static final Elements UNREAD = unread(Elements.class);

  /** Type utilities nothing here reads. */
  private static final Types UNREAD_TYPES = unread(Types.class);

  private static <T> T unread(Class<T> utilities) {
    return utilities.cast(
        Proxy.newProxyInstance(
            utilities.getClassLoader(),
            new Class<?>[] {utilities},
            (proxy, method, args) -> {
              throw new AssertionError("nothing here reads them: " + method.getName());
            }));
  }

  @Test
  @DisplayName("hands back the package and element utilities it was made with")
  void handsBackWhatItWasMadeWith() {
    GenerationContext context = new GenerationContext("com.example", UNREAD, UNREAD_TYPES);

    assertThat(context.targetPackage()).isEqualTo("com.example");
    assertThat(context.elements()).isSameAs(UNREAD);
  }

  @Test
  @DisplayName("is a final class, not a record, so it can grow without breaking a plugin")
  void isAFinalClassNotARecord() {
    assertThat(GenerationContext.class.isRecord()).isFalse();
    assertThat(Modifier.isFinal(GenerationContext.class.getModifiers())).isTrue();
  }

  @Test
  @DisplayName("refuses a null package, naming it")
  void refusesANullPackage() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext(null, UNREAD, UNREAD_TYPES))
        .withMessage("targetPackage");
  }

  @Test
  @DisplayName("refuses null element utilities, naming them")
  void refusesNullElements() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext("com.example", null, UNREAD_TYPES))
        .withMessage("elements");
  }

  @Test
  @DisplayName("refuses null type utilities, naming them")
  void refusesNullTypes() {
    assertThatNullPointerException()
        .isThrownBy(() -> new GenerationContext("com.example", UNREAD, null))
        .withMessage("types");
  }

  @Nested
  @DisplayName("made with no type utilities, as before 0.7.0")
  @SuppressWarnings("removal") // pins the deprecated constructor until its removal
  class WithoutTypes {

    @Test
    @DisplayName("hands back the package and element utilities it was made with")
    void handsBackWhatItWasMadeWith() {
      GenerationContext context = new GenerationContext("com.example", UNREAD);

      assertThat(context.targetPackage()).isEqualTo("com.example");
      assertThat(context.elements()).isSameAs(UNREAD);
    }

    @Test
    @DisplayName("refuses a null package or null element utilities, naming each")
    void refusesNulls() {
      assertThatNullPointerException()
          .isThrownBy(() -> new GenerationContext(null, UNREAD))
          .withMessage("targetPackage");
      assertThatNullPointerException()
          .isThrownBy(() -> new GenerationContext("com.example", null))
          .withMessage("elements");
    }
  }
}
