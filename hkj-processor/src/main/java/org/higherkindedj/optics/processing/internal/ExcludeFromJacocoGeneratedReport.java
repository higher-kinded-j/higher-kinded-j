// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing.internal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method or type as excluded from JaCoCo coverage measurement.
 *
 * <p>JaCoCo (since 0.8.2) automatically filters out any element annotated with an annotation whose
 * simple name contains {@code "Generated"} and whose retention is {@code CLASS} or {@code RUNTIME}.
 * This annotation leverages that mechanism to mark <strong>structurally untestable</strong> code:
 * code the standard {@code google/compile-testing} harness cannot reach, whose in-memory {@code
 * Filer}, for one, never throws {@code IOException}. Generated files are written through {@code
 * GeneratedNames}, whose write failures stubbed environments test, so no write needs it.
 *
 * <p><strong>Usage guidelines:</strong>
 *
 * <ul>
 *   <li>Apply only to private helper methods that wrap an {@code IOException} catch around a {@code
 *       Filer}-writing call.
 *   <li>Do not use to silence coverage gaps in ordinary business logic — fix the tests instead.
 *   <li>Do not apply to public API methods; this is an internal build-metric annotation.
 * </ul>
 *
 * @see <a href="https://www.jacoco.org/jacoco/trunk/doc/changes.html">JaCoCo release notes
 *     (annotation filtering)</a>
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.TYPE})
public @interface ExcludeFromJacocoGeneratedReport {}
