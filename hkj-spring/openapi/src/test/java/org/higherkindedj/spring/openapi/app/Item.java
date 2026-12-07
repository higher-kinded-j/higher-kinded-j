// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

/**
 * An item for sale.
 *
 * @param id the item's identifier
 * @param name the item's name
 */
public record Item(String id, String name) {}
