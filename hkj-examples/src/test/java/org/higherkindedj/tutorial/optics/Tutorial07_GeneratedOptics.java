// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.optics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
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
 * Tutorial 07: Generated Optics — leveraging annotation processing.
 *
 * <p>Pain → Promise. Tutorials 01-06 manually defined every lens / prism / traversal. That is fine
 * for learning the mechanics, but in real code we never write {@code Lens.of(...)} by hand: the
 * annotation processor reads our records and sealed interfaces and emits a companion class with one
 * optic per field / variant / collection.
 *
 * <pre>
 *   &#064;GenerateLenses
 *   &#064;GenerateTraversals
 *   record User(String name, int age, List&lt;Address&gt; addresses) {}
 *
 *   // Generated:
 *   //   UserLenses.name() / age() / addresses()
 *   //   UserTraversals.addresses()  // a Traversal&lt;User, Address&gt;
 * </pre>
 *
 * <p>Java idiom anchor: this is the optics equivalent of Lombok's {@code @Wither} or AutoValue
 * generated builders — same boilerplate-elimination, but the generated artifact is a value (an
 * optic), not a method.
 *
 * <p>Key Annotations: - @GenerateLenses: Creates lenses for all fields in a record
 * - @GeneratePrisms: Creates prisms for all variants of a sealed interface - @GenerateTraversals:
 * Creates traversals for collection fields
 *
 * <p>Generated classes: - RecordNameLenses: contains lens instances and with* helper methods -
 * InterfaceNamePrisms: contains prism instances for each variant - RecordNameTraversals: contains
 * traversal instances for collections
 */
public class Tutorial07_GeneratedOptics {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  /*
   * ========================================================================
   * NOTE: This Tutorial Focuses on GENERATED Optics (The Right Way!)
   * ========================================================================
   *
   * This tutorial shows you how to use annotation processing to generate optics automatically.
   * This is the CORRECT approach for production code!
   *
   * Key takeaways:
   * ────────────────────────────────────────────────────────────────────────
   * - Use @GenerateLenses, @GeneratePrisms, and @GenerateTraversals
   * - The annotation processor generates all optics at compile time
   * - Generated optics are type-safe, optimised, and zero-cost abstractions
   * - No manual optic writing needed!
   *
   * The manual helpers below are ONLY used to support exercises where
   * we demonstrate advanced traversal patterns. In your code, even these
   * would be generated automatically!
   */

  // Sealed interfaces must be at class level
  @GeneratePrisms
  sealed interface Result2 {}

  record Success2(String message) implements Result2 {}

  record Failure2(String error) implements Result2 {}

  @GeneratePrisms
  sealed interface NotificationType7 {}

  record Email7(String to, String subject) implements NotificationType7 {}

  record SMS7(String phoneNumber, String message) implements NotificationType7 {}

  // Manual helpers for advanced exercises (normally @GenerateTraversals would handle this)

  /**
   * Helper to create a Traversal for List fields (FOR EDUCATIONAL PURPOSES -
   * use @GenerateTraversals in production)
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
   * Helper to create a Traversal for Map fields (FOR EDUCATIONAL PURPOSES - use @GenerateTraversals
   * in production)
   */
  static <S, K, V> Traversal<S, V> mapTraversal(
      Function<S, Map<K, V>> getter, BiFunction<S, Map<K, V>, S> setter) {
    return new Traversal<S, V>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<V, Kind<F, V>> f, S s, Applicative<F> applicative) {
        Map<K, V> map = getter.apply(s);
        // Note: traverseMap doesn't exist in the library, so we'll convert to list
        var values = new ArrayList<>(map.values());
        var valuesKind = Traversals.traverseList(values, f, applicative);
        return applicative.map(
            newValues -> {
              var newMap = new LinkedHashMap<K, V>();
              var keyIter = map.keySet().iterator();
              var valueIter = newValues.iterator();
              while (keyIter.hasNext() && valueIter.hasNext()) {
                newMap.put(keyIter.next(), valueIter.next());
              }
              return setter.apply(s, newMap);
            },
            valuesKind);
      }
    };
  }

  /**
   * Exercise 1: Using {@code @GenerateLenses}.
   *
   * <pre>
   *   // Nudge:    The generated class reads a field, sets a field, and has a shortcut for setting
   *   //           one.
   *   // Strategy: get, on the name lens, takes the person. set, on the age lens, takes the new age
   *   //           and the person. withEmail, on PersonLenses, takes the person and the new email.
   *   // Spoiler:  PersonLenses.name().get(person)
   *   //           PersonLenses.age().set(31, person)
   *   //           PersonLenses.withEmail(person, "new@example.com")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: read / set / with-helper via @GenerateLenses")
  void exercise1_generatedLenses() {
    @GenerateLenses
    record Person(String name, int age, String email) {}

    // Manual implementation (annotation processor would generate this)
    class PersonLenses {
      public static Lens<Person, String> name() {
        return Lens.of(Person::name, (p, newName) -> new Person(newName, p.age(), p.email()));
      }

      public static Lens<Person, Integer> age() {
        return Lens.of(Person::age, (p, newAge) -> new Person(p.name(), newAge, p.email()));
      }

      public static Lens<Person, String> email() {
        return Lens.of(Person::email, (p, newEmail) -> new Person(p.name(), p.age(), newEmail));
      }

      public static Person withEmail(Person p, String newEmail) {
        return new Person(p.name(), p.age(), newEmail);
      }
    }

    Person person = new Person("Alice", 30, "alice@example.com");

    // TODO: Read the person's name with the generated lens
    String name = answerRequired();

    // TODO: Set the person's age to 31 with the generated lens
    Person updated = answerRequired();

    // TODO: Change the email to "new@example.com" with the generated helper method
    Person updated2 = answerRequired();

    assertThat(name).isEqualTo("Alice");
    assertThat(updated.age()).isEqualTo(31);
    assertThat(updated2.email()).isEqualTo("new@example.com");
  }

  /**
   * Exercise 2: Using {@code @GeneratePrisms}.
   *
   * <pre>
   *   // Nudge:    Each variant has its own prism, which can take the variant out of a Result2 or
   *   //           make a Result2 from it.
   *   // Strategy: getOptional, on the success prism, takes the result. build, on the failure
   *   //           prism, takes a new Failure2.
   *   // Spoiler:  ResultPrisms.success().getOptional(result)
   *   //           ResultPrisms.failure().build(new Failure2("Error"))
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: getOptional / build via @GeneratePrisms")
  void exercise2_generatedPrisms() {
    // Manual implementation (annotation processor would generate this)
    class ResultPrisms {
      public static Prism<Result2, Success2> success() {
        return Prism.of(r -> r instanceof Success2 s ? Optional.of(s) : Optional.empty(), s -> s);
      }

      public static Prism<Result2, Failure2> failure() {
        return Prism.of(r -> r instanceof Failure2 f ? Optional.of(f) : Optional.empty(), f -> f);
      }
    }

    Result2 result = new Success2("Operation completed");

    // TODO: Extract the Success2 from result with the generated prism
    Optional<Success2> successOpt = answerRequired();

    assertThat(successOpt.isPresent()).isTrue();
    assertThat(successOpt.get().message()).isEqualTo("Operation completed");

    // TODO: Construct a Result2 that failed with the error "Error", using the generated prism
    Result2 failure = answerRequired();

    assertThat(failure).isInstanceOf(Failure2.class);
  }

  /**
   * Exercise 3: Using {@code @GenerateTraversals} for List fields.
   *
   * <pre>
   *   // Nudge:    Generated traversal for the items field.
   *   // Strategy: items, on CartTraversals, takes no arguments.
   *   // Spoiler:  CartTraversals.items()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: traversal over a List field via @GenerateTraversals")
  void exercise3_generatedTraversals() {
    @GenerateLenses
    record Item(String name, double price) {}

    @GenerateTraversals
    record Cart(List<Item> items) {}

    // Manual implementation (annotation processor would generate this)
    class CartTraversals {
      public static Traversal<Cart, Item> items() {
        return listTraversal(Cart::items, (c, items) -> new Cart(items));
      }
    }

    Cart cart = new Cart(List.of(new Item("Widget", 10.0), new Item("Gadget", 20.0)));

    // TODO: Access all items with the generated traversal
    Traversal<Cart, Item> itemsTraversal = answerRequired();

    // Apply 10% discount to all items
    Cart discounted =
        Traversals.modify(itemsTraversal, item -> new Item(item.name(), item.price() * 0.9), cart);

    assertThat(discounted.items().get(0).price()).isCloseTo(9.0, within(0.01));
    assertThat(discounted.items().get(1).price()).isCloseTo(18.0, within(0.01));
  }

  /**
   * Exercise 4: Compose generated lenses across three records.
   *
   * <pre>
   *   // Nudge:    One Lens for each step inwards: company, address, city. The result is still a
   *   //           Lens.
   *   // Strategy: andThen, on the company lens, takes the address lens. On the result, it takes
   *   //           the city lens.
   *   // Spoiler:  EmployeeLenses.company()
   *   //               .andThen(CompanyLenses.address())
   *   //               .andThen(AddressLenses.city())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: compose generated lenses (Employee → Company → Address → city)")
  void exercise4_combiningGeneratedOptics() {
    @GenerateLenses
    record Address(String street, String city) {}

    @GenerateLenses
    record Company(String name, Address address) {}

    @GenerateLenses
    record Employee(String name, Company company) {}

    // Manual implementations (annotation processor would generate these)
    class AddressLenses {
      public static Lens<Address, String> street() {
        return Lens.of(Address::street, (a, newStreet) -> new Address(newStreet, a.city()));
      }

      public static Lens<Address, String> city() {
        return Lens.of(Address::city, (a, newCity) -> new Address(a.street(), newCity));
      }
    }

    class CompanyLenses {
      public static Lens<Company, String> name() {
        return Lens.of(Company::name, (c, newName) -> new Company(newName, c.address()));
      }

      public static Lens<Company, Address> address() {
        return Lens.of(Company::address, (c, newAddress) -> new Company(c.name(), newAddress));
      }
    }

    class EmployeeLenses {
      public static Lens<Employee, String> name() {
        return Lens.of(Employee::name, (e, newName) -> new Employee(newName, e.company()));
      }

      public static Lens<Employee, Company> company() {
        return Lens.of(Employee::company, (e, newCompany) -> new Employee(e.name(), newCompany));
      }
    }

    Employee emp =
        new Employee("Alice", new Company("TechCorp", new Address("123 Main", "Springfield")));

    // TODO: Compose the generated lenses to access the employee's company's city
    Lens<Employee, String> cityLens = answerRequired();

    assertThat(cityLens.get(emp)).isEqualTo("Springfield");

    Employee updated = cityLens.set("Shelbyville", emp);
    assertThat(updated.company().address().city()).isEqualTo("Shelbyville");
  }

  /**
   * Exercise 5: Generated traversal for Map values.
   *
   * <pre>
   *   // Nudge:    Generated traversal traverses the map values.
   *   // Strategy: products, on InventoryTraversals, takes no arguments.
   *   // Spoiler:  InventoryTraversals.products()
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: traversal over Map values via @GenerateTraversals")
  void exercise5_generatedMapTraversals() {
    @GenerateLenses
    record Product(String name, double price) {}

    @GenerateTraversals
    record Inventory(Map<String, Product> products) {}

    // Manual implementation (annotation processor would generate this)
    class InventoryTraversals {
      public static Traversal<Inventory, Product> products() {
        return mapTraversal(Inventory::products, (i, products) -> new Inventory(products));
      }
    }

    Inventory inventory =
        new Inventory(
            Map.of(
                "PROD-1", new Product("Widget", 10.0),
                "PROD-2", new Product("Gadget", 20.0)));

    // TODO: Access all products in the map with the generated traversal
    Traversal<Inventory, Product> productsTraversal = answerRequired();

    // Increase all prices by 10%
    Inventory updated =
        Traversals.modify(
            productsTraversal, p -> new Product(p.name(), p.price() * 1.1), inventory);

    assertThat(updated.products().get("PROD-1").price()).isCloseTo(11.0, within(0.01));
    assertThat(updated.products().get("PROD-2").price()).isCloseTo(22.0, within(0.01));
  }

  /**
   * Exercise 6: Using {@code with*} helpers for convenient updates.
   *
   * <pre>
   *   // Nudge:    The generated class has a shortcut for each field, beside its lenses.
   *   // Strategy: withName, on UserLenses, takes the user and the new name.
   *   // Spoiler:  UserLenses.withName(user, "Bob")
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: with* helpers as a more discoverable alias for lens.set")
  void exercise6_withHelpers() {
    @GenerateLenses
    record User(String id, String name, String email, boolean active) {}

    // Manual implementation (annotation processor would generate this)
    class UserLenses {
      public static Lens<User, String> id() {
        return Lens.of(User::id, (u, newId) -> new User(newId, u.name(), u.email(), u.active()));
      }

      public static Lens<User, String> name() {
        return Lens.of(
            User::name, (u, newName) -> new User(u.id(), newName, u.email(), u.active()));
      }

      public static Lens<User, String> email() {
        return Lens.of(
            User::email, (u, newEmail) -> new User(u.id(), u.name(), newEmail, u.active()));
      }

      public static Lens<User, Boolean> active() {
        return Lens.of(
            User::active, (u, newActive) -> new User(u.id(), u.name(), u.email(), newActive));
      }

      public static User withName(User u, String newName) {
        return new User(u.id(), newName, u.email(), u.active());
      }
    }

    User user = new User("user1", "Alice", "alice@example.com", true);

    // Using lens.set() (functional style)
    User updated1 = UserLenses.name().set("Bob", user);

    // TODO: Make the same update with the generated with* helper
    User updated2 = answerRequired();

    assertThat(updated1.name()).isEqualTo("Bob");
    assertThat(updated2.name()).isEqualTo("Bob");

    // with* methods are more discoverable in IDE autocomplete
    // Type "UserLenses.with" and see all available field setters
  }

  /**
   * Exercise 7: All three generators in one realistic scenario.
   *
   * <pre>
   *   // Nudge:    Go through every notification, keep the emails, and stop at the subject.
   *   // Strategy: andThen, on the notifications traversal, takes the type lens, then the email
   *   //           prism, then the subject lens, each lifted by asTraversal.
   *   // Spoiler:  NotificationQueueTraversals.notifications()
   *   //               .andThen(NotificationLenses.type().asTraversal())
   *   //               .andThen(NotificationTypePrisms.email().asTraversal())
   *   //               .andThen(EmailLenses.subject().asTraversal())
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: Lens + Prism + Traversal in a notification system")
  void exercise7_complexScenario() {
    @GenerateLenses
    record Notification(String id, NotificationType7 type, boolean sent) {}

    @GenerateTraversals
    record NotificationQueue(List<Notification> notifications) {}

    // Manual implementations (annotation processor would generate these)
    class EmailLenses {
      public static Lens<Email7, String> to() {
        return Lens.of(Email7::to, (e, newTo) -> new Email7(newTo, e.subject()));
      }

      public static Lens<Email7, String> subject() {
        return Lens.of(Email7::subject, (e, newSubject) -> new Email7(e.to(), newSubject));
      }
    }

    class SMSLenses {
      public static Lens<SMS7, String> phoneNumber() {
        return Lens.of(SMS7::phoneNumber, (s, newPhone) -> new SMS7(newPhone, s.message()));
      }

      public static Lens<SMS7, String> message() {
        return Lens.of(SMS7::message, (s, newMessage) -> new SMS7(s.phoneNumber(), newMessage));
      }
    }

    class NotificationTypePrisms {
      public static Prism<NotificationType7, Email7> email() {
        return Prism.of(nt -> nt instanceof Email7 e ? Optional.of(e) : Optional.empty(), e -> e);
      }

      public static Prism<NotificationType7, SMS7> sms() {
        return Prism.of(nt -> nt instanceof SMS7 s ? Optional.of(s) : Optional.empty(), s -> s);
      }
    }

    class NotificationLenses {
      public static Lens<Notification, String> id() {
        return Lens.of(Notification::id, (n, newId) -> new Notification(newId, n.type(), n.sent()));
      }

      public static Lens<Notification, NotificationType7> type() {
        return Lens.of(
            Notification::type, (n, newType) -> new Notification(n.id(), newType, n.sent()));
      }

      public static Lens<Notification, Boolean> sent() {
        return Lens.of(
            Notification::sent, (n, newSent) -> new Notification(n.id(), n.type(), newSent));
      }

      public static Notification withSent(Notification n, boolean newSent) {
        return new Notification(n.id(), n.type(), newSent);
      }
    }

    class NotificationQueueTraversals {
      public static Traversal<NotificationQueue, Notification> notifications() {
        return listTraversal(
            NotificationQueue::notifications,
            (nq, notifications) -> new NotificationQueue(notifications));
      }
    }

    NotificationQueue queue =
        new NotificationQueue(
            List.of(
                new Notification("1", new Email7("user@example.com", "Welcome"), false),
                new Notification("2", new SMS7("555-1234", "Code: 1234"), false),
                new Notification("3", new Email7("admin@example.com", "Alert"), false)));

    // TODO: Build a composition that:
    // 1. Traverses all notifications
    // 2. Filters to Email types only
    // 3. Gets the email subject
    Traversal<NotificationQueue, String> emailSubjectsTraversal = answerRequired();

    List<String> subjects = Traversals.getAll(emailSubjectsTraversal, queue);
    assertThat(subjects).containsExactly("Welcome", "Alert");

    // Mark all notifications as sent
    NotificationQueue updated =
        Traversals.modify(
            NotificationQueueTraversals.notifications(),
            n -> NotificationLenses.withSent(n, true),
            queue);

    assertThat(updated.notifications().get(0).sent()).isTrue();
    assertThat(updated.notifications().get(1).sent()).isTrue();
  }

  /**
   * Congratulations! You've completed Tutorial 07: Generated Optics
   *
   * <p>You now understand: ✓ How to use @GenerateLenses for automatic lens creation ✓ How to
   * use @GeneratePrisms for sealed interface variants ✓ How to use @GenerateTraversals for
   * collections ✓ How generated optics compose like manual ones ✓ How to use with* helpers for
   * convenient updates ✓ How to combine all three annotations in real scenarios
   *
   * <p>Next: Tutorial 08 - Real World Optics
   */
}
