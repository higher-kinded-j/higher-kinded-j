// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi.app;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import java.util.Iterator;
import java.util.List;
import org.higherkindedj.hkt.Semigroups;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.FreePath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VStreamPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.spring.http.ErrorStatus;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * One handler method per shape the return-value handlers write. Only the {@code Either} lookups
 * run; the rest exist to be described.
 */
@RestController
@RequestMapping("/shop")
public class ShopController {

  private static final Item WIDGET = new Item("w1", "Widget");

  /** Creates the controller. */
  public ShopController() {}

  /**
   * Looks an item up, failing with the error named by {@code kind}.
   *
   * @param kind which outcome to return
   * @return the item or the error
   */
  @GetMapping("/items/{kind}")
  public Either<ShopError, Item> item(@PathVariable("kind") String kind) {
    return switch (kind) {
      case "found" -> Either.right(WIDGET);
      case "missing" -> Either.left(new ShopError.ItemNotFound(kind));
      case "out-of-stock" -> Either.left(new ShopError.OutOfStock(kind));
      case "reserved" -> Either.left(new ShopError.AlreadyReserved(kind));
      case "discontinued" -> Either.left(new ShopError.Discontinued(kind));
      case "declined" -> Either.left(new ShopError.PaymentDeclined(kind));
      case "locked" -> Either.left(new ShopError.Locked(kind));
      case "throttled" -> Either.left(new ShopError.Throttled(30));
      case "throttled-long" -> Either.left(new ShopError.Throttled(90));
      case "rejected" -> Either.left(new ShopError.Rejected(418));
      default -> Either.left(new ShopError.Unexplained(kind));
    };
  }

  /**
   * Looks several items up at once, failing with every error.
   *
   * @param kind {@code discontinued} for a batch whose errors all declare 410, else a mixed one
   * @return the item or the errors
   */
  @GetMapping("/batches/{kind}")
  public Either<NonEmptyList<ShopError>, Item> batch(@PathVariable("kind") String kind) {
    return kind.equals("discontinued")
        ? Either.left(
            NonEmptyList.of(new ShopError.Discontinued("a"), new ShopError.Discontinued("b")))
        : Either.left(
            NonEmptyList.of(new ShopError.Discontinued("a"), new ShopError.ItemNotFound("b")));
  }

  /**
   * Creates an item.
   *
   * @param item the item
   * @return the created item, at 201
   */
  @PostMapping("/items")
  @ResponseStatus(HttpStatus.CREATED)
  public EitherPath<ShopError, Item> create(@RequestBody Item item) {
    return Path.right(item);
  }

  /**
   * Deletes an item.
   *
   * @param id the item's identifier
   * @return nothing, at 204
   */
  @DeleteMapping("/items/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public Either<ShopError, Unit> delete(@PathVariable("id") String id) {
    return Either.right(Unit.INSTANCE);
  }

  /**
   * Touches an item.
   *
   * @param id the item's identifier
   * @return nothing, at 200
   */
  @PutMapping("/items/{id}")
  public Either<ShopError, Unit> touch(@PathVariable("id") String id) {
    return Either.right(Unit.INSTANCE);
  }

  /**
   * Returns an item that may come with warnings.
   *
   * @return the item, with any warnings
   */
  @GetMapping("/warned")
  public EitherOrBoth<NonEmptyList<String>, Item> warned(
      @RequestParam(name = "both", defaultValue = "false") boolean both) {
    return both
        ? EitherOrBoth.both(NonEmptyList.of("low stock"), WIDGET)
        : EitherOrBoth.right(WIDGET);
  }

  /**
   * Parses an item, locating every bad field.
   *
   * @param item the wire item
   * @return the item, or every located error
   */
  @PostMapping("/parse")
  public Validated<NonEmptyList<FieldError>, Item> parse(@RequestBody Item item) {
    return item.name().isBlank()
        ? Validated.invalid(NonEmptyList.of(new FieldError(List.of("name"), "must not be blank")))
        : Validated.valid(item);
  }

  /**
   * Checks an item, accumulating plain messages.
   *
   * @param item the item
   * @return the item, or every message
   */
  @PostMapping("/check")
  public ValidationPath<List<String>, Item> check(@RequestBody Item item) {
    return item.name().isBlank()
        ? Path.invalid(List.of("name must not be blank"), Semigroups.list())
        : Path.valid(item, Semigroups.list());
  }

  /**
   * Finds an item, or nothing.
   *
   * @return the item, if any
   */
  @GetMapping("/maybe")
  public MaybePath<Item> maybe(@RequestParam(name = "found", defaultValue = "true") boolean found) {
    return found ? Path.just(WIDGET) : Path.nothing();
  }

  /**
   * Computes an item that may throw.
   *
   * @return the item
   */
  @GetMapping("/try")
  public TryPath<Item> attempt(@RequestParam(name = "fail", defaultValue = "false") boolean fail) {
    return fail ? Path.failure(new IllegalArgumentException("no such item")) : Path.success(WIDGET);
  }

  /**
   * Reads an item by an effect.
   *
   * @return the item
   */
  @GetMapping("/io")
  public IOPath<Item> io(@RequestParam(name = "fail", defaultValue = "false") boolean fail) {
    return Path.io(
        () -> {
          if (fail) {
            throw new IllegalArgumentException("no such item");
          }
          return WIDGET;
        });
  }

  /**
   * Fetches an item asynchronously.
   *
   * @return the item
   */
  @GetMapping("/future")
  public CompletableFuturePath<Item> future() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Fetches an item on a virtual thread.
   *
   * @return the item
   */
  @GetMapping("/vtask")
  public VTaskPath<Item> vtask() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Streams the items.
   *
   * @return the items, one event each
   */
  @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public VStreamPath<Item> stream() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Streams the items as events with ids of their own.
   *
   * @return the events, one for each item
   */
  @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public VStreamPath<ServerSentEvent<Item>> events() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Streams ticks that carry nothing.
   *
   * @return the ticks, one event each
   */
  @GetMapping(value = "/ticks", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public VStreamPath<Unit> ticks() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Runs a program that produces an item.
   *
   * @return the program
   */
  @GetMapping("/free")
  public FreePath<IdKind.Witness, Item> free() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Looks an item up, with responses written by hand.
   *
   * @return the item or the error
   */
  @GetMapping("/explicit")
  @ApiResponses({
    @ApiResponse(responseCode = "200", description = "The item"),
    @ApiResponse(responseCode = "302", description = "Moved elsewhere"),
    @ApiResponse(responseCode = "203", description = "From a cache"),
    @ApiResponse(responseCode = "204", description = "Nothing to send"),
    @ApiResponse(responseCode = "404", description = "No such item"),
    @ApiResponse(
        responseCode = "409",
        description = "Written by hand",
        content =
            @Content(
                mediaType = "application/json",
                schema = @Schema(implementation = String.class))),
    @ApiResponse(responseCode = "400", description = "A status the handler never writes")
  })
  public Either<ShopError, Item> explicit() {
    return Either.right(WIDGET);
  }

  /**
   * Looks an item up, with responses declared on the operation and one by one.
   *
   * @return the item or the error
   */
  @GetMapping("/declared")
  @Operation(responses = @ApiResponse(responseCode = "404", description = "Gone missing"))
  @ApiResponse(responseCode = "503", description = "Down for maintenance")
  public Either<ShopError, Item> declared() {
    return Either.right(WIDGET);
  }

  /**
   * Queues an item, which is accepted whether it is ready or still pending.
   *
   * @return the item, or the pending error at the same status
   */
  @PostMapping("/queue")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public Either<Pending, Item> queue() {
    return Either.left(new Pending("q1"));
  }

  /**
   * Reserves several items, failing with an array of errors.
   *
   * @return the item, or the errors
   */
  @GetMapping("/reserve")
  public Either<ShopError.OutOfStock[], Item> reserve() {
    return Either.left(new ShopError.OutOfStock[] {new ShopError.OutOfStock("a")});
  }

  /**
   * Parses an item, locating every bad field in an array.
   *
   * @param item the wire item
   * @return the item, or every located error
   */
  @PostMapping("/parse-array")
  public Validated<FieldError[], Item> parseArray(@RequestBody Item item) {
    return Validated.valid(item);
  }

  /**
   * Parses an item, failing with one located error.
   *
   * @param item the wire item
   * @return the item, or the located error
   */
  @PostMapping("/parse-one")
  public Validated<FieldError, Item> parseOne(@RequestBody Item item) {
    return Validated.valid(item);
  }

  /**
   * Checks an item, failing with one message.
   *
   * @param item the item
   * @return the item, or the message
   */
  @PostMapping("/check-one")
  public Validated<String, Item> checkOne(@RequestBody Item item) {
    return Validated.valid(item);
  }

  /**
   * Checks an item, failing with a collection that declares its own status.
   *
   * @return the item, or the problems
   */
  @GetMapping("/problems")
  public Either<Problems, Item> problems() {
    return Either.left(new Problems(List.of("too long")));
  }

  /**
   * Looks an item up, failing with an error type that can be extended.
   *
   * @param kind {@code conflict} for a subclass that declares its own status, else the base class
   * @return the item or the error
   */
  @GetMapping("/open/{kind}")
  public Either<OpenFailure, Item> open(@PathVariable("kind") String kind) {
    return Either.left(kind.equals("conflict") ? new ConflictingFailure() : new OpenFailure());
  }

  /** An error class that can be extended, which declares 400. */
  @ErrorStatus(400)
  public static class OpenFailure {

    /** Creates the error. */
    public OpenFailure() {}

    /**
     * Returns the reason.
     *
     * @return the reason
     */
    public String getReason() {
      return "failed";
    }
  }

  /** A subclass that declares its own status, which the base class cannot show. */
  @ErrorStatus(409)
  public static class ConflictingFailure extends OpenFailure {

    /** Creates the error. */
    public ConflictingFailure() {}
  }

  /**
   * Refuses an item, with an error generic in the detail it carries.
   *
   * @return the item or the error
   */
  @GetMapping("/refusal")
  public Either<Rejection<String>, Item> refusal() {
    return Either.left(new Refused<>("sold out"));
  }

  /**
   * Refuses several items at once.
   *
   * @return the item or the errors
   */
  @GetMapping("/refusals")
  public Either<List<Rejection<String>>, Item> refusals() {
    return Either.left(List.of(new Refused<>("sold out")));
  }

  /**
   * Refusals generic in the detail they carry.
   *
   * @param <T> the detail's type
   */
  public sealed interface Rejection<T> permits Refused {}

  /**
   * A refusal and its detail.
   *
   * @param detail why the item was refused
   * @param <T> the detail's type
   */
  @ErrorStatus(422)
  public record Refused<T>(T detail) implements Rejection<T> {}

  /**
   * Checks an item's price range, failing with an error generic in an F-bounded type.
   *
   * @return the item or the error
   */
  @GetMapping("/range")
  public Either<RangeError, Item> range() {
    return Either.left(new OutOfRange<>(1, 9));
  }

  /** Errors about a range of comparable values. */
  public sealed interface RangeError permits OutOfRange {}

  /**
   * A value outside its range, generic in a type that compares with itself.
   *
   * @param min the least allowed
   * @param max the greatest allowed
   * @param <T> the compared type
   */
  @ErrorStatus(416)
  public record OutOfRange<T extends Comparable<? super T>>(T min, T max) implements RangeError {}

  /**
   * An error that is still a success: the item is queued.
   *
   * @param id the queued item
   */
  @ErrorStatus(202)
  public record Pending(String id) {}

  /**
   * Problems that declare their own status, whatever they hold.
   *
   * @param items the problems
   */
  @ErrorStatus(422)
  public record Problems(List<String> items) implements Iterable<String> {
    @Override
    public Iterator<String> iterator() {
      return items.iterator();
    }
  }

  /**
   * Returns a plain DTO that nests the Higher-Kinded-J types.
   *
   * @return the report
   */
  @GetMapping("/report")
  public Report report() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Returns a DTO that refers to itself through the Higher-Kinded-J types.
   *
   * @return the category
   */
  @GetMapping("/category")
  public Category category() {
    throw new UnsupportedOperationException("described, never called");
  }

  /**
   * Returns an Either inside a ResponseEntity, which Jackson writes in its wire shape.
   *
   * @return the wrapped Either
   */
  @GetMapping("/wrapped")
  public ResponseEntity<Either<ShopError, Item>> wrapped() {
    return ResponseEntity.ok(Either.right(WIDGET));
  }
}
