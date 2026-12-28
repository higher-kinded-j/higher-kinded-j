// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.tutorial.optics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.util.Affines;
import org.higherkindedj.optics.util.Prisms;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tutorial 04: Affine Basics — focusing on zero-or-one elements.
 *
 * <p>Pain → Promise. An {@link Optional} field inside a record needs three lines of code to update
 * safely:
 *
 * <pre>
 *   user.email().ifPresent(e -&gt; { ... });
 *   // or
 *   String e = user.email().orElseThrow();
 *   user = new User(user.name(), Optional.of(e.toUpperCase())); // copy + Optional.of
 * </pre>
 *
 * <p>An {@link Affine} captures the same shape as one composable optic:
 *
 * <pre>
 *   user = userEmailAffine.modify(String::toUpperCase, user);
 * </pre>
 *
 * <p>Decision guide:
 *
 * <table>
 *   <tr><th>Optic</th><th>Focus count</th><th>Use case</th></tr>
 *   <tr><td>Lens</td><td>Exactly 1</td><td>Required field</td></tr>
 *   <tr><td>Prism</td><td>0 or 1 (variant)</td><td>Sum-type case</td></tr>
 *   <tr><td>Affine</td><td>0 or 1 (optional)</td><td>Optional field</td></tr>
 *   <tr><td>Traversal</td><td>0 to many</td><td>Collection</td></tr>
 * </table>
 *
 * <p>Affine vs Prism: both focus on zero-or-one, but Prism can {@code build} a complete structure
 * (e.g. constructing a {@code Circle} from its components). Affine cannot build; it only modifies
 * existing structures.
 */
public class Tutorial04_AffineBasics {

  /** Helper method for incomplete exercises that throws a clear exception. */
  private static <T> T answerRequired() {
    throw new RuntimeException("Answer required");
  }

  // Domain model with optional fields
  record UserProfile(String username, Optional<ContactInfo> contact) {}

  record ContactInfo(String email, Optional<String> phone) {}

  // Configuration with optional sections
  record AppConfig(String appName, Optional<DatabaseConfig> database) {}

  record DatabaseConfig(String host, int port) {}

  /**
   * Exercise 1: {@code Affines.some()} for Optional fields.
   *
   * <pre>
   *   // Nudge:    An Affine reads a potentially absent value into an Optional.
   *   // Strategy: Call someAffine.getOptional(...) with present.
   *   // Spoiler:  someAffine.getOptional(present)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 1: Affines.some() extracts the inner value of an Optional")
  void exercise1_usingSomeAffine() {
    Affine<Optional<String>, String> someAffine = Affines.some();

    Optional<String> present = Optional.of("hello");
    Optional<String> empty = Optional.empty();

    // TODO: Extract the value from 'present' using someAffine
    Optional<String> extracted = answerRequired();

    assertThat(extracted).isPresent();
    assertThat(extracted.get()).isEqualTo("hello");

    // Affine returns empty when the Optional is empty
    Optional<String> notPresent = someAffine.getOptional(empty);
    assertThat(notPresent).isEmpty();
  }

  /**
   * Exercise 2: Affine.set always succeeds.
   *
   * <pre>
   *   // Nudge:    Setting through an Affine writes the new value even when the source is empty.
   *   // Strategy: Call someAffine.set(...) with "world" and empty.
   *   // Spoiler:  someAffine.set("world", empty)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 2: Affine.set always succeeds, even on absent source")
  void exercise2_settingWithAffine() {
    Affine<Optional<String>, String> someAffine = Affines.some();

    Optional<String> empty = Optional.empty();

    // TODO: Set "world" into the empty Optional using someAffine
    Optional<String> updated = answerRequired();

    assertThat(updated).isPresent();
    assertThat(updated.get()).isEqualTo("world");
  }

  /**
   * Exercise 3: Lens + Prism = Affine.
   *
   * <pre>
   *   // Nudge:    Compose the total field lens with the partial Optional prism to form an Affine.
   *   // Strategy: Compose databaseLens and somePrism with andThen(...).
   *   // Spoiler:  databaseLens.andThen(somePrism)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 3: Lens andThen Prism produces an Affine")
  void exercise3_lensAndPrismComposition() {
    // Lens to access the optional database field
    Lens<AppConfig, Optional<DatabaseConfig>> databaseLens =
        Lens.of(AppConfig::database, (config, db) -> new AppConfig(config.appName(), db));

    // Prism to extract the value from Optional
    Prism<Optional<DatabaseConfig>, DatabaseConfig> somePrism = Prisms.some();

    // TODO: Compose databaseLens with somePrism to form an Affine
    Affine<AppConfig, DatabaseConfig> databaseAffine = answerRequired();

    AppConfig configWithDb =
        new AppConfig("MyApp", Optional.of(new DatabaseConfig("localhost", 5432)));
    AppConfig configWithoutDb = new AppConfig("MyApp", Optional.empty());

    // Test getOptional on config with database
    Optional<DatabaseConfig> db1 = databaseAffine.getOptional(configWithDb);
    assertThat(db1).isPresent();
    assertThat(db1.get().host()).isEqualTo("localhost");

    // Test getOptional on config without database
    Optional<DatabaseConfig> db2 = databaseAffine.getOptional(configWithoutDb);
    assertThat(db2).isEmpty();
  }

  /**
   * Exercise 4: matches() for presence checking.
   *
   * <pre>
   *   // Nudge:    Check whether the Affine's focus is present without allocating an Optional.
   *   // Strategy: Call someAffine.matches(...) on present and empty.
   *   // Spoiler:  someAffine.matches(present)
   *   //           someAffine.matches(empty)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 4: Affine.matches checks presence without extracting")
  void exercise4_usingMatches() {
    Affine<Optional<String>, String> someAffine = Affines.some();

    Optional<String> present = Optional.of("value");
    Optional<String> empty = Optional.empty();

    // TODO: Check presence for present and empty using someAffine
    boolean hasValue = answerRequired();
    boolean isEmpty = answerRequired();

    assertThat(hasValue).isTrue();
    assertThat(isEmpty).isFalse();
  }

  /**
   * Exercise 5: getOrElse() for default values.
   *
   * <pre>
   *   // Nudge:    Read the focused value with a fallback when absent, passing fallback before source.
   *   // Strategy: Call someAffine.getOrElse(...) with "default" and each Optional.
   *   // Spoiler:  someAffine.getOrElse("default", present)
   *   //           someAffine.getOrElse("default", empty)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 5: Affine.getOrElse provides a default for absence")
  void exercise5_usingGetOrElse() {
    Affine<Optional<String>, String> someAffine = Affines.some();

    Optional<String> present = Optional.of("configured");
    Optional<String> empty = Optional.empty();

    // TODO: Read present and empty with "default" as fallback
    String value1 = answerRequired();
    String value2 = answerRequired();

    assertThat(value1).isEqualTo("configured");
    assertThat(value2).isEqualTo("default");
  }

  /**
   * Exercise 6: Modifying with an Affine.
   *
   * <pre>
   *   // Nudge:    Transform the focused value only when present; an absent focus passes through.
   *   // Strategy: Call someAffine.modify(...) with String::toUpperCase and present.
   *   // Spoiler:  someAffine.modify(String::toUpperCase, present)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 6: Affine.modify is a no-op when the focus is absent")
  void exercise6_modifyingWithAffine() {
    Affine<Optional<String>, String> someAffine = Affines.some();

    Optional<String> present = Optional.of("hello");
    Optional<String> empty = Optional.empty();

    // TODO: Uppercase the string inside present when focused
    Optional<String> uppercased = answerRequired();

    assertThat(uppercased).isPresent();
    assertThat(uppercased.get()).isEqualTo("HELLO");

    // Modify on empty returns empty unchanged
    Optional<String> stillEmpty = someAffine.modify(String::toUpperCase, empty);
    assertThat(stillEmpty).isEmpty();
  }

  /**
   * Exercise 7: Chaining Affines for deep optional access.
   *
   * <pre>
   *   // Nudge:    Alternate field lenses and Optional prisms across both nested optional layers.
   *   // Strategy: Chain contactLens, contactPrism, phoneLens, and phonePrism using andThen(...).
   *   // Spoiler:  contactLens.andThen(contactPrism).andThen(phoneLens).andThen(phonePrism)
   * </pre>
   */
  @Test
  @DisplayName("Exercise 7: chain affines for deep optional access")
  void exercise7_chainingAffines() {
    // Lenses for the record fields
    Lens<UserProfile, Optional<ContactInfo>> contactLens =
        Lens.of(UserProfile::contact, (u, c) -> new UserProfile(u.username(), c));

    Lens<ContactInfo, Optional<String>> phoneLens =
        Lens.of(ContactInfo::phone, (c, p) -> new ContactInfo(c.email(), p));

    // Prism to extract from Optional
    Prism<Optional<ContactInfo>, ContactInfo> contactPrism = Prisms.some();
    Prism<Optional<String>, String> phonePrism = Prisms.some();

    // TODO: Compose an Affine from UserProfile to the optional phone number
    Affine<UserProfile, String> userToPhone = answerRequired();

    UserProfile userWithPhone =
        new UserProfile(
            "alice", Optional.of(new ContactInfo("alice@example.com", Optional.of("555-1234"))));

    UserProfile userWithoutPhone =
        new UserProfile("bob", Optional.of(new ContactInfo("bob@example.com", Optional.empty())));

    UserProfile userWithoutContact = new UserProfile("charlie", Optional.empty());

    // Test deep access
    Optional<String> phone1 = userToPhone.getOptional(userWithPhone);
    assertThat(phone1).contains("555-1234");

    Optional<String> phone2 = userToPhone.getOptional(userWithoutPhone);
    assertThat(phone2).isEmpty();

    Optional<String> phone3 = userToPhone.getOptional(userWithoutContact);
    assertThat(phone3).isEmpty();

    // Test deep update
    UserProfile updated = userToPhone.set("555-9999", userWithPhone);
    assertThat(userToPhone.getOptional(updated)).contains("555-9999");
  }

  /**
   * Congratulations! You've completed Tutorial 04: Affine Basics
   *
   * <p>You now understand:
   *
   * <ul>
   *   <li>How to use Affines.some() for Optional fields
   *   <li>How Lens + Prism composition produces an Affine
   *   <li>Using getOptional, set, and modify operations
   *   <li>Using matches() for presence checking
   *   <li>Using getOrElse() for default values
   *   <li>Chaining Affines for deep optional access
   *   <li>Why Affine is more precise than Traversal for zero-or-one focus
   * </ul>
   *
   * <p>Key insight: An Affine is the natural result of composing paths that might not exist. It's
   * more precise than a Traversal because it guarantees at most one element, giving you stronger
   * type guarantees.
   *
   * <p>Next: Tutorial 05 - Traversal Basics
   */
}
