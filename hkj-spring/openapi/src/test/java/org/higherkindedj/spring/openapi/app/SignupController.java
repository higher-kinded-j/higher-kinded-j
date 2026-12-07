// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.openapi.app.ShopController.Refused;
import org.higherkindedj.spring.openapi.app.ShopController.Rejection;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * One handler method per way Spring validates a parameter before the method runs, and the bean
 * validation bridge writes the failure as the 422 leg.
 */
@RestController
@RequestMapping("/signup")
public class SignupController {

  /** Creates the controller. */
  public SignupController() {}

  /**
   * Signs a customer up, from a body Bean Validation checks first.
   *
   * @param signup the request
   * @return the customer's item, or a shop error
   */
  @PostMapping
  public Either<ShopError, Item> signup(@Valid @RequestBody Signup signup) {
    return Either.right(new Item(signup.id(), signup.name()));
  }

  /**
   * Signs a customer up, keeping the failures in a {@code BindingResult}, so Spring never turns the
   * request away.
   *
   * @param signup the request
   * @param result its failures
   * @return the customer's item, named for whether the request was valid
   */
  @PostMapping("/held")
  public Item held(@Valid @RequestBody Signup signup, BindingResult result) {
    return new Item(signup.id(), result.hasErrors() ? "invalid" : signup.name());
  }

  /**
   * Parses a sign-up, whose own failures are written as Bean Validation's are.
   *
   * @param signup the request
   * @return the customer's item, or every located error
   */
  @PostMapping("/parsed")
  public Validated<NonEmptyList<FieldError>, Item> parsed(@Valid @RequestBody Signup signup) {
    return Validated.valid(new Item(signup.id(), signup.name()));
  }

  /**
   * Signs a customer up, refusing some at the status a failed request gets too.
   *
   * @param signup the request
   * @return the customer's item, or the refusal
   */
  @PostMapping("/refused")
  public Either<Rejection<String>, Item> refused(@Valid @RequestBody Signup signup) {
    return signup.name().equals("nobody")
        ? Either.left(new Refused<>("no such customer"))
        : Either.right(new Item(signup.id(), signup.name()));
  }

  /**
   * Signs a customer up, with the failed request's response described by hand.
   *
   * @param signup the request
   * @return the customer's item
   */
  @PostMapping("/explained")
  @ApiResponse(responseCode = "422", description = "Check the form")
  @ApiResponse(responseCode = "404", description = "No such customer")
  public Item explained(@Valid @RequestBody Signup signup) {
    return new Item(signup.id(), signup.name());
  }

  /**
   * Signs a customer up, answering at the status a failed request gets too.
   *
   * @param signup the request
   * @return the customer's item
   */
  @PostMapping("/pending")
  @ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
  public Item pending(@Valid @RequestBody Signup signup) {
    return new Item(signup.id(), signup.name());
  }

  /**
   * Returns a page of items, whose size Spring's method validation checks.
   *
   * @param size the page size, at least one
   * @return the first item
   */
  @GetMapping("/page")
  public Item page(@RequestParam("size") @Min(1) int size) {
    return new Item("p" + size, "Page");
  }

  /**
   * Returns an item for some tags, each of which Spring's method validation checks.
   *
   * @param tags the tags, each at least two characters long
   * @return the item
   */
  @GetMapping("/tagged")
  public Item tagged(@RequestParam("tags") List<@Size(min = 2) String> tags) {
    return new Item("t", String.join(",", tags));
  }

  /**
   * Signs several customers up, each of whom Spring's method validation checks.
   *
   * @param signups the requests
   * @return the first customer's item
   */
  @PostMapping("/batch")
  public Item batch(@RequestBody List<@Valid Signup> signups) {
    return new Item(signups.getFirst().id(), signups.getFirst().name());
  }

  /**
   * Returns an item for a name no one checks.
   *
   * @param name the name
   * @return the item
   */
  @GetMapping("/unchecked")
  public Item unchecked(@RequestParam("name") String name) {
    return new Item("u", name);
  }
}
