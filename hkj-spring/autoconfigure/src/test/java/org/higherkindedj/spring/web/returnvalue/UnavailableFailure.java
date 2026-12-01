// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.higherkindedj.spring.http.ErrorStatus;

/**
 * A failure that declares its own status on its type, shared by the failure handlers' tests: each
 * handler must write 503 in place of its configured failure status.
 */
@ErrorStatus(503)
class UnavailableFailure extends RuntimeException {

  UnavailableFailure() {
    super("unavailable");
  }
}
