// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * Helpers shared by hkj's own processors; not part of hkj-processor's API.
 *
 * <p>The module does not export the package, so a generator plugin compiled on the module path
 * cannot name its types. One compiled on the class path can, and must not: the package can change
 * in any release. A plugin compiles against {@code spi}, {@code generator} and {@code util}.
 */
package org.higherkindedj.optics.processing.internal;
