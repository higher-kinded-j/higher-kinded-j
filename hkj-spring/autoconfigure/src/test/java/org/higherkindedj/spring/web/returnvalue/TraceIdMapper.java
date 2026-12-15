// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.higherkindedj.hkt.context.RequestContext;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * A mapper that writes each {@code Boolean} as the trace id bound while it writes, or {@code
 * "unbound"}.
 *
 * <p>A handler's own bodies, such as a timeout's, hold a {@code Boolean}, so a test reads from the
 * written body which bindings the thread that wrote it had.
 */
final class TraceIdMapper {

  private TraceIdMapper() {}

  static JsonMapper create() {
    return JsonMapper.builder()
        .addModule(new SimpleModule().addSerializer(Boolean.class, new TraceIdSerializer()))
        .build();
  }

  private static final class TraceIdSerializer extends StdSerializer<Boolean> {

    TraceIdSerializer() {
      super(Boolean.class);
    }

    @Override
    public void serialize(Boolean value, JsonGenerator gen, SerializationContext ctxt) {
      gen.writeString(RequestContext.TRACE_ID.orElse("unbound"));
    }
  }
}
