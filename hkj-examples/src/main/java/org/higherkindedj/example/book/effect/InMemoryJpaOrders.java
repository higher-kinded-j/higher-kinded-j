// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.higherkindedj.example.book.optics.cast.Order;

/** A {@link JpaOrders} held in memory, for the chapter's examples and their tests. */
public final class InMemoryJpaOrders implements JpaOrders {

  private final Map<UUID, Order> orders = new ConcurrentHashMap<>();

  private InMemoryJpaOrders() {}

  /** A repository that starts out holding the given orders. */
  public static InMemoryJpaOrders of(Order... initial) {
    InMemoryJpaOrders repository = new InMemoryJpaOrders();
    for (Order order : initial) {
      repository.orders.put(order.id(), order);
    }
    return repository;
  }

  @Override
  public Optional<Order> findById(UUID id) {
    return Optional.ofNullable(orders.get(id));
  }

  @Override
  public Order save(Order order) {
    orders.put(order.id(), order);
    return order;
  }
}
