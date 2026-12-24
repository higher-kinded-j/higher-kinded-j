// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.capstone;

import java.util.UUID;
import org.higherkindedj.example.book.effect.capstone.OrderService.Placed;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.hkt.effect.EitherPath;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The capstone's order service behind one Spring endpoint. It sits with the tests, so the examples'
 * own artifact stays free of Spring.
 */
// ANCHOR: controller
@RestController
@RequestMapping("/orders")
public class OrderController {

  private final OrderService service;

  public OrderController(OrderService service) {
    this.service = service;
  }

  @PostMapping("/{id}/placement")
  public EitherPath<OrderError, Placed> place(
      @PathVariable UUID id, @RequestBody OrderRequest request) {
    // The edge: the path runs here, on the request's thread, and its typed result goes to Spring
    return service.place(id, request).toEitherPath();
  }
}
// ANCHOR_END: controller
