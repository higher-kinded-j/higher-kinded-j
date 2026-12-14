// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.

/** Runs Higher-Kinded-J's parallel operations on JDK 25's preview {@code StructuredTaskScope}. */
@org.jspecify.annotations.NullMarked
module org.higherkindedj.structured {
  requires transitive org.higherkindedj.core;

  exports org.higherkindedj.structured;

  provides org.higherkindedj.hkt.vtask.spi.ScopeEngine with
      org.higherkindedj.structured.StructuredScopeEngine;
}
