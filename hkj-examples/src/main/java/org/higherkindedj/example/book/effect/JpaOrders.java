// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.util.Optional;
import java.util.UUID;
import org.higherkindedj.example.book.optics.cast.Order;

// ANCHOR: jpa_orders
/** Stands in for a Spring Data repository: a search gives an {@code Optional}, as Spring's does. */
public interface JpaOrders {

  Optional<Order> findById(UUID id);

  /** Stores the order and gives back the order as stored. */
  Order save(Order order);
}
// ANCHOR_END: jpa_orders
