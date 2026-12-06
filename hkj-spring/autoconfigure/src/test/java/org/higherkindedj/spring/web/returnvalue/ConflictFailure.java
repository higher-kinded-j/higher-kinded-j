// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.higherkindedj.spring.http.ErrorStatus;

/**
 * A failure that declares 409, a client error, shared by the failure handlers' tests: each handler
 * must write the status, and log the failure below ERROR as one line with no stack trace.
 */
@ErrorStatus(409)
class ConflictFailure extends RuntimeException {

  ConflictFailure() {
    super("conflict");
  }
}
