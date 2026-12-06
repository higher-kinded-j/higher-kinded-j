// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.higherkindedj.hkt.validated.Validated;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.boot.test.json.JacksonTester;
import org.springframework.boot.test.json.JsonContent;
import org.springframework.context.annotation.Configuration;

/**
 * A {@code @JsonTest} slice with no {@code @ImportAutoConfiguration} serialises a {@code Validated}
 * as the running application does: the starter's {@code AutoConfigureJson.imports} brings in {@link
 * HkjJacksonAutoConfiguration}, so the slice's {@code JsonMapper} carries the Jackson module.
 */
@JsonTest
@DisplayName("A @JsonTest slice loads the starter's Jackson module unprompted")
class JsonTestSliceTest {

  @Configuration(proxyBeanMethods = false)
  static class SliceConfiguration {}

  record Signup(Validated<List<String>, Integer> age) {}

  @Autowired private JacksonTester<Signup> json;

  @Test
  @DisplayName("an Invalid writes the tagged shape and reads back equal")
  void invalidRoundTrips() throws Exception {
    Signup signup = new Signup(Validated.invalid(List.of("too young", "not a number")));

    JsonContent<Signup> written = json.write(signup);

    assertThat(written).extractingJsonPathBooleanValue("$.age.valid").isFalse();
    assertThat(written)
        .extractingJsonPathArrayValue("$.age.errors")
        .containsExactly("too young", "not a number");
    assertThat(json.parseObject(written.getJson())).isEqualTo(signup);
  }

  @Test
  @DisplayName("a Valid writes the tagged shape and reads back equal")
  void validRoundTrips() throws Exception {
    Signup signup = new Signup(Validated.valid(42));

    JsonContent<Signup> written = json.write(signup);

    assertThat(written).extractingJsonPathBooleanValue("$.age.valid").isTrue();
    assertThat(written).extractingJsonPathNumberValue("$.age.value").isEqualTo(42);
    assertThat(json.parseObject(written.getJson())).isEqualTo(signup);
  }
}
