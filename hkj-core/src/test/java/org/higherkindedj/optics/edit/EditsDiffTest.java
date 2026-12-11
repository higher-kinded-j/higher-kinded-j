// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.edit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.focus.FocusPath;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Edits.diff / Change - two full values compared into located edits")
class EditsDiffTest {

  record Contact(String email, @Nullable String phone) {}

  record Order(Contact contact, String sku, int quantity, List<String> tags) {}

  private static final FocusPath<Order, Contact> CONTACT =
      FocusPath.of(
          Lens.of(Order::contact, (o, c) -> new Order(c, o.sku(), o.quantity(), o.tags())),
          "contact");
  private static final FocusPath<Order, String> SKU =
      FocusPath.of(
          Lens.of(Order::sku, (o, s) -> new Order(o.contact(), s, o.quantity(), o.tags())), "sku");
  private static final FocusPath<Order, Integer> QUANTITY =
      FocusPath.of(
          Lens.of(Order::quantity, (o, q) -> new Order(o.contact(), o.sku(), q, o.tags())),
          "quantity");
  private static final FocusPath<Order, List<String>> TAGS =
      FocusPath.of(
          Lens.of(Order::tags, (o, t) -> new Order(o.contact(), o.sku(), o.quantity(), t)), "tags");
  private static final FocusPath<Contact, String> EMAIL =
      FocusPath.of(Lens.of(Contact::email, (c, e) -> new Contact(e, c.phone())), "email");
  private static final FocusPath<Contact, @Nullable String> PHONE =
      FocusPath.of(Lens.of(Contact::phone, (c, p) -> new Contact(c.email(), p)), "phone");
  private static final FocusPath<Order, String> CONTACT_EMAIL = CONTACT.via(EMAIL);
  private static final FocusPath<Order, @Nullable String> CONTACT_PHONE = CONTACT.via(PHONE);

  private static final List<FocusPath<Order, ?>> EVERY_FIELD =
      List.of(CONTACT, SKU, QUANTITY, TAGS);

  private static final Order PRIOR =
      new Order(new Contact("a@example.com", "555"), "LAMP", 1, List.of("new"));

  @Nested
  @DisplayName("Edits.diff - which fields it reports")
  class DiffReportTests {

    @Test
    @DisplayName("should report one change per field that differs, in field order")
    void shouldReportDifferingFieldsInOrder() {
      Order next = new Order(PRIOR.contact(), "LAMP-2", 4, PRIOR.tags());

      List<Change<Order, ?>> changes = Edits.diff(PRIOR, next, QUANTITY, CONTACT, SKU, TAGS);

      assertThat(changes).extracting(Change::pathString).containsExactly("quantity", "sku");
      assertThat(changes).<Object>extracting(Change::before).containsExactly(1, "LAMP");
      assertThat(changes).<Object>extracting(Change::after).containsExactly(4, "LAMP-2");
    }

    @Test
    @DisplayName("should report nothing for a value compared with itself or with its equal")
    void shouldReportNothingForEqualValues() {
      Order equal = new Order(new Contact("a@example.com", "555"), "LAMP", 1, List.of("new"));

      assertThat(Edits.diff(PRIOR, PRIOR, EVERY_FIELD)).isEmpty();
      assertThat(Edits.diff(PRIOR, equal, EVERY_FIELD)).isEmpty();
      assertThat(Edits.combine(Edits.diff(PRIOR, equal, EVERY_FIELD)).apply(PRIOR)).isSameAs(PRIOR);
    }

    @Test
    @DisplayName("should report nothing with no fields to compare")
    void shouldReportNothingWithoutFields() {
      Order next = new Order(PRIOR.contact(), "LAMP-2", 4, PRIOR.tags());

      assertThat(Edits.diff(PRIOR, next)).isEmpty();
      assertThat(Edits.diff(PRIOR, next, List.of())).isEmpty();
    }

    @Test
    @DisplayName("should compare as deep as the path goes")
    void shouldCompareAsDeepAsThePath() {
      Order next = new Order(new Contact("b@example.com", "555"), "LAMP", 1, PRIOR.tags());

      assertThat(Edits.diff(PRIOR, next, CONTACT))
          .singleElement()
          .hasToString(
              "contact: Contact[email=a@example.com, phone=555]"
                  + " -> Contact[email=b@example.com, phone=555]");
      assertThat(Edits.diff(PRIOR, next, CONTACT_EMAIL, CONTACT_PHONE))
          .singleElement()
          .hasToString("contact.email: a@example.com -> b@example.com");
    }

    @Test
    @DisplayName("should compare a collection whole")
    void shouldCompareCollectionWhole() {
      Order next = new Order(PRIOR.contact(), "LAMP", 1, List.of("new", "sale"));

      assertThat(Edits.diff(PRIOR, next, TAGS))
          .singleElement()
          .hasToString("tags: [new] -> [new, sale]");
    }

    @Test
    @DisplayName("should report a nullable focus that is cleared or filled")
    void shouldReportNullableFocus() {
      Order cleared = new Order(new Contact("a@example.com", null), "LAMP", 1, PRIOR.tags());

      List<Change<Order, ?>> clear = Edits.diff(PRIOR, cleared, CONTACT_PHONE);
      List<Change<Order, ?>> fill = Edits.diff(cleared, PRIOR, CONTACT_PHONE);

      assertThat(clear).singleElement().hasToString("contact.phone: 555 -> null");
      assertThat(fill).singleElement().hasToString("contact.phone: null -> 555");
      assertThat(Edits.combine(clear).apply(PRIOR)).isEqualTo(cleared);
      assertThat(Edits.combine(fill).apply(cleared)).isEqualTo(PRIOR);
      assertThat(Edits.diff(cleared, cleared, CONTACT_PHONE)).isEmpty();
    }

    @Test
    @DisplayName("should return an immutable list that the caller's field list cannot change")
    void shouldReturnImmutableList() {
      List<FocusPath<Order, ?>> fields = new ArrayList<>(List.of(SKU));

      List<Change<Order, ?>> changes =
          Edits.diff(PRIOR, new Order(PRIOR.contact(), "X", 1, PRIOR.tags()), fields);
      fields.clear();

      assertThat(changes).singleElement().hasToString("sku: LAMP -> X");
      assertThatThrownBy(changes::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("should report an array as changed unless both sides hold the same one")
    void shouldCompareAnArrayByIdentity() {
      record Blob(byte[] bytes) {}
      FocusPath<Blob, byte[]> bytes = FocusPath.of(Lens.of(Blob::bytes, (_, b) -> new Blob(b)));
      byte[] shared = {1, 2};

      assertThat(Edits.diff(new Blob(shared), new Blob(shared), bytes)).isEmpty();
      assertThat(Edits.diff(new Blob(shared), new Blob(shared.clone()), bytes)).hasSize(1);
    }

    @Test
    @DisplayName("should report a field listed twice, twice")
    void shouldReportAFieldListedTwiceTwice() {
      Order next = new Order(PRIOR.contact(), "X", 1, PRIOR.tags());

      assertThat(Edits.diff(PRIOR, next, SKU, SKU))
          .extracting(Change::toString)
          .containsExactly("sku: LAMP -> X", "sku: LAMP -> X");
    }

    @Test
    @DisplayName("should reject null values, null fields and a null field")
    void shouldRejectNulls() {
      assertThatNullPointerException()
          .isThrownBy(() -> Edits.diff(null, PRIOR, SKU))
          .withMessage("prior must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Edits.diff(PRIOR, null, SKU))
          .withMessage("next must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Edits.diff(PRIOR, PRIOR, (FocusPath<Order, ?>[]) null))
          .withMessage("fields must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Edits.diff(PRIOR, PRIOR, (List<FocusPath<Order, ?>>) null))
          .withMessage("fields must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Edits.diff(PRIOR, PRIOR, Arrays.asList(SKU, null)))
          .withMessage("field must not be null");
    }
  }

  @Nested
  @DisplayName("Edits.diff - what its changes write")
  class DiffWriteTests {

    @Test
    @DisplayName("should agree with a sparse capture on prior, and differ where a field has moved")
    void shouldDifferFromSparseCaptureOffPrior() {
      // The request resubmits the SKU unchanged and raises the quantity.
      Order next = new Order(PRIOR.contact(), "LAMP", 4, PRIOR.tags());
      Order reRead = new Order(PRIOR.contact(), "LAMP-B", 1, PRIOR.tags());

      Update<Order> fromDiff = Edits.combine(Edits.diff(PRIOR, next, SKU, QUANTITY));
      Update<Order> captured =
          Edits.combine(
              Edit.setIfPresent(SKU, next.sku()), Edit.setIfPresent(QUANTITY, next.quantity()));

      assertThat(fromDiff.apply(PRIOR)).isEqualTo(captured.apply(PRIOR)).isEqualTo(next);
      assertThat(fromDiff.apply(reRead).sku()).isEqualTo("LAMP-B");
      assertThat(captured.apply(reRead).sku()).isEqualTo("LAMP");
    }

    @Test
    @DisplayName("should feed accumulate, alone or beside fallible edits")
    void shouldFeedAccumulate() {
      Order next = new Order(PRIOR.contact(), "LAMP-2", 4, PRIOR.tags());
      List<Change<Order, ?>> changes = Edits.diff(PRIOR, next, EVERY_FIELD);
      List<FallibleEdit<Order>> withGoodEmail = new ArrayList<>(changes);
      withGoodEmail.add(Edit.parseIfPresent(CONTACT_EMAIL, "b@example.com", Validated::validNel));
      List<FallibleEdit<Order>> withBadEmail = new ArrayList<>(changes);
      withBadEmail.add(
          Edit.parseIfPresent(
              CONTACT_EMAIL, "nobody", _ -> Validated.invalidNel(FieldError.of("not an address"))));

      assertThatValidated(Edits.accumulate(changes).apply(PRIOR)).isValid().hasValue(next);
      assertThatValidated(Edits.accumulate(withGoodEmail).apply(PRIOR))
          .isValid()
          .hasValue(new Order(new Contact("b@example.com", "555"), "LAMP-2", 4, PRIOR.tags()));
      assertThat(Edits.accumulate(withBadEmail).apply(PRIOR))
          .hasToString("Invalid(NonEmptyList[contact.email: not an address])");
    }

    @Test
    @DisplayName("should write a listed path's whole focus, over what the source changed inside it")
    void shouldWriteWholeFocusOfACoarsePath() {
      Order next = new Order(new Contact("b@example.com", "555"), "LAMP", 1, PRIOR.tags());
      Order reRead = new Order(new Contact("a@example.com", "999"), "LAMP", 1, PRIOR.tags());

      assertThat(Edits.combine(Edits.diff(PRIOR, next, CONTACT)).apply(reRead).contact())
          .isEqualTo(new Contact("b@example.com", "555"));
      assertThat(Edits.combine(Edits.diff(PRIOR, next, CONTACT_EMAIL)).apply(reRead).contact())
          .isEqualTo(new Contact("b@example.com", "999"));
    }

    @Test
    @DisplayName("should write overlapping fields to the same result in either order")
    void shouldWriteOverlappingFieldsConsistently() {
      Order next = new Order(new Contact("b@example.com", null), "LAMP", 1, PRIOR.tags());

      assertThat(Edits.combine(Edits.diff(PRIOR, next, CONTACT, CONTACT_EMAIL)).apply(PRIOR))
          .isEqualTo(Edits.combine(Edits.diff(PRIOR, next, CONTACT_EMAIL, CONTACT)).apply(PRIOR))
          .isEqualTo(next);
    }

    @Test
    @DisplayName("should leave a computed field stale when a part it reads is written")
    void shouldNotReplayAFieldComputedFromAnothersPart() {
      record Point(int x, int y) {}
      FocusPath<Point, Integer> x =
          FocusPath.of(Lens.of(Point::x, (p, v) -> new Point(v, p.y())), "x");
      FocusPath<Point, Integer> sum =
          FocusPath.of(Lens.of(p -> p.x() + p.y(), (p, v) -> new Point(p.x(), v - p.x())), "sum");
      Point prior = new Point(1, 2);
      Point next = new Point(2, 1);

      List<Change<Point, ?>> changes = Edits.diff(prior, next, x, sum);

      assertThat(changes).extracting(Change::pathString).containsExactly("x");
      assertThat(sum.get(Edits.combine(changes).apply(prior)))
          .isEqualTo(4)
          .isNotEqualTo(sum.get(next));
    }
  }

  @Nested
  @DisplayName("Edits.diff - fields a constructor checks together")
  class DiffCoupledFieldsTests {

    record Range(int lo, int hi) {
      Range {
        if (lo > hi) {
          throw new IllegalArgumentException("lo > hi");
        }
      }
    }

    record Ends(int lo, int hi) {}

    private static final FocusPath<Range, Integer> RANGE_LO =
        FocusPath.of(Lens.of(Range::lo, (r, lo) -> new Range(lo, r.hi())), "lo");
    private static final FocusPath<Range, Integer> RANGE_HI =
        FocusPath.of(Lens.of(Range::hi, (r, hi) -> new Range(r.lo(), hi)), "hi");
    private static final Lens<Range, Ends> ENDS =
        Lens.of(r -> new Ends(r.lo(), r.hi()), (_, e) -> new Range(e.lo(), e.hi()));
    private static final FocusPath<Ends, Integer> LO =
        FocusPath.of(Lens.of(Ends::lo, (e, lo) -> new Ends(lo, e.hi())), "lo");
    private static final FocusPath<Ends, Integer> HI =
        FocusPath.of(Lens.of(Ends::hi, (e, hi) -> new Ends(e.lo(), hi)), "hi");

    private static final Range PRIOR_RANGE = new Range(1, 3);
    private static final Range NEXT_RANGE = new Range(5, 10);

    @Test
    @DisplayName("should throw from a field-by-field write the constructor refuses on the way")
    void shouldThrowFieldByField() {
      Update<Range> update = Edits.combine(Edits.diff(PRIOR_RANGE, NEXT_RANGE, RANGE_LO, RANGE_HI));

      assertThatIllegalArgumentException()
          .isThrownBy(() -> update.apply(PRIOR_RANGE))
          .withMessage("lo > hi");
    }

    @Test
    @DisplayName("should construct once when the foci are compared and written onto the focus")
    void shouldConstructOnceOntoFocus() {
      List<Change<Ends, ?>> changes =
          Edits.diff(ENDS.get(PRIOR_RANGE), ENDS.get(NEXT_RANGE), LO, HI);

      assertThat(changes).extracting(Change::toString).containsExactly("lo: 1 -> 5", "hi: 3 -> 10");
      assertThatValidated(Edits.accumulate(ENDS, changes).apply(PRIOR_RANGE))
          .isValid()
          .hasValue(NEXT_RANGE);
    }
  }

  @Nested
  @DisplayName("Change - a pure edit that records what it does")
  class ChangeTests {

    private static final Change<Order, Integer> QUANTITY_CHANGE = new Change<>(QUANTITY, 1, 4);

    @Test
    @DisplayName("should write after at its path, whatever the source holds there")
    void shouldWriteAfterUnconditionally() {
      Order moved = new Order(PRIOR.contact(), "LAMP", 9, PRIOR.tags());

      assertThat(QUANTITY_CHANGE.toUpdate().apply(PRIOR).quantity()).isEqualTo(4);
      assertThat(QUANTITY_CHANGE.toUpdate().apply(moved).quantity()).isEqualTo(4);
    }

    @Test
    @DisplayName("should be a pure edit: always valid, and at() leaves it as it is")
    void shouldBeAPureEdit() {
      assertThatValidated(QUANTITY_CHANGE.toValidated()).isValid();
      Change<Order, Integer> located = QUANTITY_CHANGE.at("order");
      assertThat(located).isSameAs(QUANTITY_CHANGE);
      assertThatNullPointerException()
          .isThrownBy(() -> QUANTITY_CHANGE.at(null))
          .withMessage("label must not be null");
      assertThat(Edits.combine(QUANTITY_CHANGE).apply(PRIOR).quantity()).isEqualTo(4);
    }

    @Test
    @DisplayName("should name its path as the path does")
    void shouldNameItsPath() {
      Change<Order, String> email = new Change<>(CONTACT_EMAIL, "a", "b");

      assertThat(email.path()).isSameAs(CONTACT_EMAIL);
      assertThat(email.segments()).containsExactly("contact", "email");
      assertThat(email.pathString()).isEqualTo("contact.email");
      assertThat(email).hasToString("contact.email: a -> b");
    }

    @Test
    @DisplayName("should render an unlabelled path's change as its values alone")
    void shouldRenderUnlabelledPath() {
      FocusPath<Order, String> unlabelled =
          FocusPath.of(
              Lens.of(Order::sku, (o, s) -> new Order(o.contact(), s, o.quantity(), o.tags())));

      assertThat(new Change<>(unlabelled, "LAMP", "LAMP-2")).hasToString("LAMP -> LAMP-2");
    }

    @Test
    @DisplayName("should reject a null path")
    void shouldRejectNullPath() {
      assertThatNullPointerException()
          .isThrownBy(() -> new Change<Order, Integer>(null, 1, 4))
          .withMessage("path must not be null");
    }
  }
}
