// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import java.util.Map;
import org.higherkindedj.spring.http.ErrorStatus;
import org.higherkindedj.spring.http.HttpHeaderCarrier;
import org.higherkindedj.spring.http.HttpStatusCarrier;

/** Each variant reaches its status by a different rule. */
public sealed interface ShopError {

  /** 404 by the class-name heuristic. */
  record ItemNotFound(String id) implements ShopError {}

  /** 409 by its own annotation. */
  @ErrorStatus(409)
  record OutOfStock(String id) implements ShopError {}

  /** 409 by its own annotation, sharing the response with OutOfStock. */
  @ErrorStatus(409)
  record AlreadyReserved(String id) implements ShopError {}

  /** 410 by its own annotation. */
  @ErrorStatus(410)
  record Discontinued(String id) implements ShopError {}

  /** 402 by the hkj.web.error-status-mappings table. */
  record PaymentDeclined(String reason) implements ShopError {}

  /** 423 by an ErrorStatusResolver built with forType. */
  record Locked(String id) implements ShopError {}

  /** 429 or 503 by an ErrorStatusResolver that reads the wait; also sets Retry-After. */
  record Throttled(int seconds) implements ShopError, HttpHeaderCarrier {
    @Override
    public Map<String, String> headers() {
      return Map.of("Retry-After", Integer.toString(seconds));
    }
  }

  /** Whatever status the value carries. */
  record Rejected(int httpStatus) implements ShopError, HttpStatusCarrier {}

  /** The configured default, 500. */
  record Unexplained(String why) implements ShopError {}
}
