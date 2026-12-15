// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * A serialiser that fails with an {@link Error}, as one whose class is missing at run time does.
 */
final class UnwritableStrings extends StdSerializer<String> {

  private UnwritableStrings() {
    super(String.class);
  }

  /** Returns a mapper that cannot write a string, so it can write no error body either. */
  static JsonMapper mapper() {
    return JsonMapper.builder()
        .addModule(new SimpleModule().addSerializer(String.class, new UnwritableStrings()))
        .build();
  }

  @Override
  public void serialize(String value, JsonGenerator generator, SerializationContext context) {
    throw new NoClassDefFoundError("com/example/Missing");
  }
}
