// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.optics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.annotations.GenerateLenses;
import org.higherkindedj.optics.annotations.GeneratePrisms;
import org.higherkindedj.optics.annotations.GenerateTraversals;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 06: Optics Composition — combining different optic types.
 *
 * <p>Pain → Promise. Real domain models mix product types (records) and sum types (sealed
 * interfaces) and collections, all nested. Hand-rolled traversal + variant-check + update is one
 * function per shape:
 *
 * <pre>
 *   for (Order order : orders) {
 *       if (order.status() instanceof Shipped s) {
 *           // mutate the tracking number on every Shipped order
 *       }
 *   }
 * </pre>
 *
 * <p>Composed optics turn the same expression into a single declared path:
 *
 * <pre>
 *   var allShippedTracking = Traversals.&lt;Order&gt;forList()    // Traversal
 *       .andThen(OrderLenses.status())                       // Lens
 *       .andThen(OrderStatusPrisms.shipped().asTraversal())  // Prism -&gt; Traversal
 *       .andThen(ShippedLenses.tracking().asTraversal());    // Lens -&gt; Traversal
 *   List&lt;Order&gt; updated = allShippedTracking.modify(
 *       String::toUpperCase, orders);
 * </pre>
 *
 * <p>Composition rules: the result is always the weakest of the composed optics (Lens &gt; Affine
 * &gt; Traversal). Compose a Lens and a Prism, get an Affine. Compose an Affine and a Traversal,
 * get a Traversal.
 *
 * <p>Key Concepts:
 *
 * <ul>
 *   <li>Lens + Lens = Lens (guaranteed path to guaranteed path)
 *   <li>Lens + Prism = Affine (guaranteed path to optional branch - zero or one focus)
 *   <li>Lens + Traversal = Traversal (guaranteed path to many elements)
 *   <li>Prism + Lens = Affine (optional branch to guaranteed field - zero or one focus)
 *   <li>Prism + Prism = Prism (optional to optional)
 *   <li>Traversal + Traversal = Traversal (many to many)
 *   <li>All optics can be converted to Traversal for maximum composability
 * </ul>
 *
 * <p><strong>Important:</strong> When composing a Lens with a Prism (or vice versa), the result is
 * an Affine because the Prism might not match, resulting in zero-or-one focus.
 */
public class Tutorial06_OpticsComposition {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /*
   * ========================================================================
   * IMPORTANT: Manual Optics Implementation (For Educational Purposes Only)
   * ========================================================================
   *
   * This tutorial demonstrates composing different optic types (Lens, Prism, Traversal).
   * We manually implement some optics to show how composition works.
   * This is ONLY for learning - in real projects, NEVER write these manually!
   *
   * What you should do in real projects:
   * ────────────────────────────────────────────────────────────────────────
   * 1. Annotate records with @GenerateLenses
   * 2. Annotate sealed interfaces with @GeneratePrisms
   * 3. Annotate list fields with @GenerateTraversals
   * 4. The annotation processor generates everything automatically
   *
   * The manual implementations help you understand how different optics
   * compose together to navigate complex structures.
   */

  // Shared sealed interfaces for exercises (must be at class level)

  // PaymentMethod for exercises 1-2
  @GeneratePrisms
  sealed interface PaymentMethod1 permits CreditCard1, BankAccount1, Cash1 {}

  @GenerateLenses
  record CreditCard1(String number, String cvv) implements PaymentMethod1 {}

  @GenerateLenses
  record BankAccount1(String accountNumber, String routingNumber) implements PaymentMethod1 {}

  record Cash1() implements PaymentMethod1 {}

  // JsonValue for exercises 4-5
  @GeneratePrisms
  sealed interface JsonValue1 permits JsonString1, JsonNumber1, JsonObject1, JsonArray1 {}

  @GenerateLenses
  record JsonString1(String value) implements JsonValue1 {}

  record JsonNumber1(double value) implements JsonValue1 {}

  @GenerateLenses
  record JsonObject1(String name, JsonValue1 data) implements JsonValue1 {}

  @GenerateLenses
  @GenerateTraversals
  record JsonArray1(List<JsonValue1> values) implements JsonValue1 {}

  // Contact for exercise 7
  @GeneratePrisms
  sealed interface Contact1 permits Email1, Phone1 {}

  @GenerateLenses
  record Email1(String address) implements Contact1 {}

  record Phone1(String number) implements Contact1 {}

  /**
   * Manual helper to create a Traversal for List fields within a structure.
   *
   * <p><b>DO NOT use this in production code!</b> Use @GenerateTraversals instead.
   *
   * @param getter Function to extract the List<A> field from structure S
   * @param setter Function to create a new S with an updated List<A>
   */
  static <S, A> Traversal<S, A> listTraversal(
      Function<S, List<A>> getter, BiFunction<S, List<A>, S> setter) {
    return new Traversal<S, A>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S s, Applicative<F> applicative) {
        List<A> list = getter.apply(s);
        Kind<F, List<A>> traversedList = Traversals.traverseList(list, f, applicative);
        return applicative.map(newList -> setter.apply(s, newList), traversedList);
      }
    };
  }

  /**
   * Exercise 1: Lens + Prism = Affine.
   *
   * <pre>
   *   // Nudge:    The result inhabits the weakest of the composed optics.
   *   // Strategy: andThen, on the payment lens, takes the credit card prism.
   *   // Spoiler:  orderToPayment.andThen(creditCardPrism)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: Lens andThen Prism produces an Affine (0..1 focus)")
  void exercise1_lensPlusPrism() {
    @GenerateLenses
    record Order(String id, PaymentMethod1 payment) {}

    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class OrderLenses {
      public static Lens<Order, PaymentMethod1> payment() {
        return Lens.of(Order::payment, (o, newPmt) -> new Order(o.id(), newPmt));
      }
    }

    class PaymentMethodPrisms {
      public static Prism<PaymentMethod1, CreditCard1> creditCard() {
        return Prism.of(
            pm -> pm instanceof CreditCard1 cc ? Optional.of(cc) : Optional.empty(), cc -> cc);
      }
    }

    Order order = new Order("ORD-001", new CreditCard1("1234-5678", "123"));
    Order cashOrder = new Order("ORD-002", new Cash1());

    Lens<Order, PaymentMethod1> orderToPayment = OrderLenses.payment();
    Prism<PaymentMethod1, CreditCard1> creditCardPrism = PaymentMethodPrisms.creditCard();

    // TODO: Replace answerRequired() with composed optic: Lens + Prism
    // This creates an Affine<Order, CreditCard> (not Prism!)
    Affine<Order, CreditCard1> orderToCreditCard = answerRequired();

    // Use Affine.getOptional to extract the credit card
    Optional<CreditCard1> card = orderToCreditCard.getOptional(order);
    assertThat(card).isPresent();
    assertThat(card.get().number()).isEqualTo("1234-5678");

    // For cash orders, the affine finds no credit cards
    Optional<CreditCard1> noCard = orderToCreditCard.getOptional(cashOrder);
    assertThat(noCard).isEmpty();
  }

  /**
   * Exercise 2: Prism + Lens = Affine.
   *
   * <pre>
   *   // Nudge:    Same composition order, opposite optic order.
   *   // Strategy: andThen, on the credit card prism, takes the CVV lens.
   *   // Spoiler:  creditCardPrism.andThen(cvvLens)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: Prism andThen Lens produces an Affine (0..1 focus)")
  void exercise2_prismPlusLens() {
    @GenerateLenses
    record Order(String id, PaymentMethod1 payment) {}

    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class PaymentMethodPrisms {
      public static Prism<PaymentMethod1, CreditCard1> creditCard() {
        return Prism.of(
            pm -> pm instanceof CreditCard1 cc ? Optional.of(cc) : Optional.empty(), cc -> cc);
      }
    }

    class CreditCardLenses {
      public static Lens<CreditCard1, String> cvv() {
        return Lens.of(CreditCard1::cvv, (cc, newCvv) -> new CreditCard1(cc.number(), newCvv));
      }
    }

    PaymentMethod1 creditCard = new CreditCard1("1234-5678", "123");
    PaymentMethod1 cash = new Cash1();

    Prism<PaymentMethod1, CreditCard1> creditCardPrism = PaymentMethodPrisms.creditCard();
    Lens<CreditCard1, String> cvvLens = CreditCardLenses.cvv();

    // TODO: Replace answerRequired() with composed optic: Prism + Lens
    // This creates an Affine<PaymentMethod, String> for the CVV (not Prism!)
    Affine<PaymentMethod1, String> cvvAffine = answerRequired();

    // Modify the CVV using Affine.modify
    PaymentMethod1 updated = cvvAffine.modify(cvv -> "999", creditCard);
    assertThat(((CreditCard1) updated).cvv()).isEqualTo("999");

    // Modifying cash payment does nothing (affine doesn't match)
    PaymentMethod1 unchangedCash = cvvAffine.modify(cvv -> "999", cash);
    assertThat(unchangedCash).isSameAs(cash);
  }

  /**
   * Exercise 3: Lens + Traversal = Traversal (0..many).
   *
   * <pre>
   *   // Nudge:    One optic already covers both steps: into the list, and along its items.
   *   // Strategy: items, on OrderTraversals, takes no arguments.
   *   // Spoiler:  OrderTraversals.items()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: Lens andThen Traversal stays a Traversal")
  void exercise3_lensPlusTraversal() {
    @GenerateLenses
    record Item(String name, double price) {}

    @GenerateLenses
    @GenerateTraversals
    record Order(String id, List<Item> items) {}

    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class OrderLenses {
      public static Lens<Order, List<Item>> items() {
        return Lens.of(Order::items, (o, newItems) -> new Order(o.id(), newItems));
      }
    }

    class OrderTraversals {
      public static Traversal<Order, Item> items() {
        return listTraversal(Order::items, (o, items) -> new Order(o.id(), items));
      }
    }

    Order order = new Order("ORD-001", List.of(new Item("Widget", 10.0), new Item("Gadget", 20.0)));

    // TODO: Focus on every item in the order: Lens + Traversal over list items
    // This creates a Traversal<Order, Item>
    Traversal<Order, Item> orderToItems = answerRequired();

    // Apply 10% discount to all items
    Order updated =
        Traversals.modify(orderToItems, item -> new Item(item.name(), item.price() * 0.9), order);

    assertThat(updated.items().get(0).price()).isCloseTo(9.0, within(0.01));
    assertThat(updated.items().get(1).price()).isCloseTo(18.0, within(0.01));
  }

  /**
   * Exercise 4: Three-step Lens + Prism + Lens, lifted to a Traversal.
   *
   * <pre>
   *   // Nudge:    A Lens, then a Prism, leaves zero or one focus. Lift the last Lens, and the
   *   //           whole chain is a Traversal.
   *   // Strategy: andThen, on the data lens, takes the string prism. On the result, it takes the
   *   //           value lens, lifted by asTraversal.
   *   // Spoiler:  dataLens.andThen(stringPrism).andThen(valueLens.asTraversal())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: Lens + Prism + Lens — note the trailing asTraversal()")
  void exercise4_complexComposition() {
    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class JsonObjectLenses {
      public static Lens<JsonObject1, JsonValue1> data() {
        return Lens.of(JsonObject1::data, (jo, newData) -> new JsonObject1(jo.name(), newData));
      }
    }

    class JsonValuePrisms {
      public static Prism<JsonValue1, JsonString1> jsonString() {
        return Prism.of(
            jv -> jv instanceof JsonString1 js ? Optional.of(js) : Optional.empty(), js -> js);
      }
    }

    class JsonStringLenses {
      public static Lens<JsonString1, String> value() {
        return Lens.of(JsonString1::value, (js, newValue) -> new JsonString1(newValue));
      }
    }

    JsonObject1 stringRoot = new JsonObject1("root", new JsonString1("Hello"));
    JsonObject1 numberRoot = new JsonObject1("root", new JsonNumber1(42.0));

    Lens<JsonObject1, JsonValue1> dataLens = JsonObjectLenses.data();
    Prism<JsonValue1, JsonString1> stringPrism = JsonValuePrisms.jsonString();
    Lens<JsonString1, String> valueLens = JsonStringLenses.value();

    // TODO: Build a chain: Lens + Prism + Lens, lifted to a Traversal
    // to access the string value inside the JsonObject's data field
    // Note: After Lens.andThen(Prism) we have an Affine; lifting the lens makes the result a
    // Traversal
    Traversal<JsonObject1, String> valueAccess = answerRequired();

    // Use Traversals.getAll to get the value (returns list with 0 or 1 element)
    List<String> values = Traversals.getAll(valueAccess, stringRoot);
    assertThat(values).containsExactly("Hello");

    // When the prism doesn't match, getAll returns empty list
    List<String> noValues = Traversals.getAll(valueAccess, numberRoot);
    assertThat(noValues).isEmpty();

    // Modify works on matching structures
    JsonObject1 updated = Traversals.modify(valueAccess, String::toUpperCase, stringRoot);
    assertThat(((JsonString1) updated.data()).value()).isEqualTo("HELLO");

    // Modify leaves non-matching structures unchanged
    JsonObject1 unchanged = Traversals.modify(valueAccess, String::toUpperCase, numberRoot);
    assertThat(unchanged.data()).isInstanceOf(JsonNumber1.class);
  }

  /**
   * Exercise 5: Traversal + Prism composition.
   *
   * <pre>
   *   // Nudge:    A Traversal followed by a Prism is still a Traversal. It skips the values that
   *   //           the Prism does not match.
   *   // Strategy: andThen, on the values traversal, takes the string prism.
   *   // Spoiler:  valuesTraversal.andThen(stringPrism)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: Traversal andThen Prism filters to matching variants")
  void exercise5_traversalPlusPrism() {
    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class JsonArrayTraversals {
      public static Traversal<JsonArray1, JsonValue1> values() {
        return listTraversal(JsonArray1::values, (ja, vals) -> new JsonArray1(vals));
      }
    }

    class JsonValuePrisms {
      public static Prism<JsonValue1, JsonString1> jsonString() {
        return Prism.of(
            jv -> jv instanceof JsonString1 js ? Optional.of(js) : Optional.empty(), js -> js);
      }
    }

    JsonArray1 array =
        new JsonArray1(
            List.of(new JsonString1("hello"), new JsonNumber1(42), new JsonString1("world")));

    Traversal<JsonArray1, JsonValue1> valuesTraversal = JsonArrayTraversals.values();
    Prism<JsonValue1, JsonString1> stringPrism = JsonValuePrisms.jsonString();

    // TODO: Replace null with composed optic: Traversal + Prism
    // to focus only on JsonString values
    Traversal<JsonArray1, JsonString1> stringValues = answerRequired();

    List<String> strings =
        Traversals.getAll(
            stringValues.andThen(Lens.of(JsonString1::value, (js, v) -> new JsonString1(v))),
            array);

    assertThat(strings).containsExactly("hello", "world");
  }

  /**
   * Exercise 6: Deep nested composition (League → Team → Player → score).
   *
   * <pre>
   *   // Nudge:    Three steps; a Traversal followed by a Lens is still a Traversal.
   *   // Strategy: andThen, on the teams traversal, takes the players traversal. On the result, it
   *   //           takes the score lens.
   *   // Spoiler:  LeagueTraversals.teams()
   *   //               .andThen(TeamTraversals.players())
   *   //               .andThen(PlayerLenses.score())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: deep nested composition across three layers")
  void exercise6_deepNestedComposition() {
    @GenerateLenses
    record Player(String name, int score) {}

    @GenerateLenses
    @GenerateTraversals
    record Team(String name, List<Player> players) {}

    @GenerateLenses
    @GenerateTraversals
    record League(String name, List<Team> teams) {}

    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class PlayerLenses {
      public static Lens<Player, Integer> score() {
        return Lens.of(Player::score, (p, newScore) -> new Player(p.name(), newScore));
      }
    }

    class TeamTraversals {
      public static Traversal<Team, Player> players() {
        return listTraversal(Team::players, (t, ps) -> new Team(t.name(), ps));
      }
    }

    class LeagueTraversals {
      public static Traversal<League, Team> teams() {
        return listTraversal(League::teams, (l, ts) -> new League(l.name(), ts));
      }
    }

    League league =
        new League(
            "Pro League",
            List.of(
                new Team("Team A", List.of(new Player("Alice", 100))),
                new Team("Team B", List.of(new Player("Bob", 90), new Player("Charlie", 110)))));

    // TODO: Replace null with a fully composed optic chain:
    // League -> teams (Traversal) -> players (Traversal) -> score (Lens)
    Traversal<League, Integer> allScores = answerRequired();

    List<Integer> scores = Traversals.getAll(allScores, league);
    assertThat(scores).containsExactly(100, 90, 110);

    // Give everyone a 5-point bonus
    League updated = Traversals.modify(allScores, score -> score + 5, league);
    List<Integer> updatedScores = Traversals.getAll(allScores, updated);
    assertThat(updatedScores).containsExactly(105, 95, 115);
  }

  /**
   * Exercise 7: Building reusable optic pipelines
   *
   * <pre>
   *   // Nudge:    Two pipelines: Lens+Lens stays a Lens; Lens+Prism+Lens is an Affine, lifted to a
   *   //           Traversal.
   *   // Strategy: andThen, on the address lens, takes the city lens. On the contact lens, it takes
   *   //           the email prism, then the email's address lens, lifted by asTraversal.
   *   // Spoiler:  userToAddress.andThen(addressToCity)
   *   //           userToContact.andThen(emailPrism).andThen(emailToAddress.asTraversal())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: build reusable optic pipelines as named values")
  void exercise7_reusableOpticPipelines() {
    @GenerateLenses
    record Address(String street, String city) {}

    @GenerateLenses
    record User(String name, Address address, Contact1 contact) {}

    // Manual implementations (simulating what annotation processor generates - FOR LEARNING ONLY)
    class AddressLenses {
      public static Lens<Address, String> city() {
        return Lens.of(Address::city, (a, newCity) -> new Address(a.street(), newCity));
      }
    }

    class UserLenses {
      public static Lens<User, Address> address() {
        return Lens.of(User::address, (u, newAddr) -> new User(u.name(), newAddr, u.contact()));
      }

      public static Lens<User, Contact1> contact() {
        return Lens.of(
            User::contact, (u, newContact) -> new User(u.name(), u.address(), newContact));
      }
    }

    class ContactPrisms {
      public static Prism<Contact1, Email1> email() {
        return Prism.of(c -> c instanceof Email1 e ? Optional.of(e) : Optional.empty(), e -> e);
      }
    }

    class EmailLenses {
      public static Lens<Email1, String> address() {
        return Lens.of(Email1::address, (e, newAddr) -> new Email1(newAddr));
      }
    }

    User user =
        new User(
            "Alice", new Address("123 Main St", "Springfield"), new Email1("alice@example.com"));

    User phoneUser =
        new User("Bob", new Address("456 Oak Ave", "Shelbyville"), new Phone1("555-1234"));

    // Define reusable optic components
    Lens<User, Address> userToAddress = UserLenses.address();
    Lens<Address, String> addressToCity = AddressLenses.city();
    Lens<User, Contact1> userToContact = UserLenses.contact();
    Prism<Contact1, Email1> emailPrism = ContactPrisms.email();
    Lens<Email1, String> emailToAddress = EmailLenses.address();

    // TODO: Compose these into useful pipelines
    // 1. User -> city (Lens + Lens = Lens)
    Lens<User, String> userToCity = answerRequired();

    // 2. User -> email address (Lens + Prism + Lens = Affine; lift the last step for a Traversal)
    Traversal<User, String> userToEmailAddress = answerRequired();

    assertThat(userToCity.get(user)).isEqualTo("Springfield");

    // Use Traversals.getAll for the email traversal
    List<String> emails = Traversals.getAll(userToEmailAddress, user);
    assertThat(emails).containsExactly("alice@example.com");

    // Phone users have no email
    List<String> noEmails = Traversals.getAll(userToEmailAddress, phoneUser);
    assertThat(noEmails).isEmpty();
  }

  /**
   * Congratulations! You've completed Tutorial 06: Optics Composition
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How Lens + Lens = Lens (guaranteed paths compose to guaranteed path)
   *   <li>How Lens + Prism = Affine (adding optionality gives zero-or-one focus)
   *   <li>How Prism + Lens = Affine (same reasoning - Prism adds optionality)
   *   <li>How to compose Lens + Traversal for bulk operations
   *   <li>How to chain complex compositions
   *   <li>How to build reusable optic pipelines
   *   <li>How to navigate deeply nested structures with type safety
   * </ul>
   *
   * <p>Next: Tutorial 07 - Generated Optics
   */
}
