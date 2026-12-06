// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import org.higherkindedj.spring.http.ErrorStatus;

/**
 * A failure that declares 4220, which is not a status code, shared by the failure handlers' tests:
 * reading its status throws, and the handler must still log the failure itself at ERROR.
 */
@ErrorStatus(4220)
class OutOfRangeFailure extends RuntimeException {

  OutOfRangeFailure() {
    super("out of range");
  }
}
