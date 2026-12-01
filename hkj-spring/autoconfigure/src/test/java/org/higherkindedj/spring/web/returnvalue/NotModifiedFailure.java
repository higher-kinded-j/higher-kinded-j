// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import java.util.Map;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;

/**
 * A failure that declares 304, a status that forbids a body, and the ETag header that goes with it,
 * shared by the handlers' tests: each handler must write the status and the header, and no body. It
 * serves as a Left, a warning or an Invalid error too.
 */
@ErrorStatus(304)
class NotModifiedFailure extends RuntimeException implements HttpHeaderCarrier {

  static final String ETAG = "\"v1\"";

  NotModifiedFailure() {
    super("not modified");
  }

  @Override
  public Map<String, String> headers() {
    return Map.of("ETag", ETAG);
  }
}
