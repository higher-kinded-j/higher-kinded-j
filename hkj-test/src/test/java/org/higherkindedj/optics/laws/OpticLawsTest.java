// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.laws;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Iso;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Optic-law helpers - every family, pass and fail paths")
class OpticLawsTest {

  record Person(String name, Optional<String> nickname) {}

  record Flag(boolean on) {}

  private static final Lens<Person, String> NAME =
      Lens.of(Person::name, (p, n) -> new Person(n, p.nickname()));
  private static final Person ADA = new Person("Ada", Optional.of("Countess"));
  private static final Person ANON = new Person("Anon", Optional.empty());

  private static final Affine<Person, String> NICKNAME =
      Affine.of(
          Person::nickname,
          (p, n) -> p.nickname().isPresent() ? new Person(p.name(), Optional.of(n)) : p);

  private static final Iso<Integer, String> INT_STRING = Iso.of(String::valueOf, Integer::parseInt);

  private static final org.higherkindedj.optics.validated.ValidatedPrism<String, Integer>
      INT_PRISM =
          org.higherkindedj.optics.validated.ValidatedPrism.of(
              s -> {
                try {
                  return org.higherkindedj.hkt.validated.Validated.validNel(Integer.parseInt(s));
                } catch (NumberFormatException e) {
                  return org.higherkindedj.hkt.validated.Validated.invalidNel(
                      org.higherkindedj.hkt.validated.FieldError.of("not a number"));
                }
              },
              String::valueOf);

  private static final Prism<String, Integer> PARSE_INT =
      Prism.of(
          s -> {
            try {
              return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
              return Optional.empty();
            }
          },
          String::valueOf);

  @Nested
  @DisplayName("Lawful optics pass every law")
  class LawfulOptics {

    @Test
    @DisplayName("iso, lens, prism, affine and traversal fixtures are lawful")
    void lawfulFixturesPass() {
      IsoLaws.assertIsoLaws(INT_STRING, 42, "42");
      LensLaws.assertLensLaws(NAME, ADA, "Grace", "Alan");
      PrismLaws.assertPrismLaws(PARSE_INT, "42", "not-a-number");
      AffineLaws.assertAffineLaws(NICKNAME, ADA, ANON, "Lady", "Countess of Lovelace");
      AffineLaws.assertSetNoOpWhenAbsent(NICKNAME, ANON, "Ghost");
      TraversalLaws.assertTraversalLaws(
          Traversals.forList(), List.of("a", "bb"), s -> s + "!", String::toUpperCase);
      ValidatedPrismLaws.assertValidatedPrismLaws(INT_PRISM, "42", "not-a-number");
    }

    @Test
    @DisplayName("a boolean lens passes with its values in either order")
    void booleanLensPassesInEitherOrder() {
      Lens<Flag, Boolean> on = Lens.of(Flag::on, (flag, value) -> new Flag(value));

      LensLaws.assertLensLaws(on, new Flag(true), false, true);
      LensLaws.assertLensLaws(on, new Flag(true), true, false);
    }

    @Test
    @DisplayName("a lens passes when one supplied value equals the current focus")
    void lensPassesWithCurrentFocus() {
      LensLaws.assertLensLaws(NAME, ADA, "Ada", "Grace");
    }

    @Test
    @DisplayName("an affine passes with its values in either order, including the present focus")
    void affinePassesInEitherOrderWithCurrentFocus() {
      AffineLaws.assertAffineLaws(NICKNAME, ADA, ANON, "Countess", "Lady");
      AffineLaws.assertAffineLaws(NICKNAME, ADA, ANON, "Lady", "Countess");
    }
  }

  @Nested
  @DisplayName("An affine that writes through an absent target")
  class WriteThroughAffine {

    private final Affine<Person, String> forcesNickname =
        Affine.of(Person::nickname, (p, n) -> new Person(p.name(), Optional.of(n)));

    @Test
    @DisplayName("passes assertAffineLaws, which checks only the laws every affine keeps")
    void passesTheLawsEveryAffineKeeps() {
      AffineLaws.assertAffineLaws(forcesNickname, ADA, ANON, "Lady", "Countess of Lovelace");
    }

    @Test
    @DisplayName("fails the opt-in assertSetNoOpWhenAbsent")
    void failsTheOptInAbsenceLaw() {
      assertThatThrownBy(() -> AffineLaws.assertSetNoOpWhenAbsent(forcesNickname, ANON, "Ghost"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("absence");
    }
  }

  @Nested
  @DisplayName("Unlawful optics fail with the law named in the message")
  class UnlawfulOptics {

    @Test
    @DisplayName("an affine that writes a placeholder into an absent target fails both absent laws")
    void placeholderAffineFailsTheAbsentLaws() {
      Affine<Person, String> writesPlaceholder =
          Affine.of(
              Person::nickname,
              (p, n) -> new Person(p.name(), Optional.of(p.nickname().isPresent() ? n : "TODO")));

      assertThatThrownBy(
              () -> AffineLaws.assertSetWhenAbsentLeavesOrWrites(writesPlaceholder, ANON, "Ghost"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-when-absent");
      assertThatThrownBy(() -> AffineLaws.assertSetSetWhenAbsent(writesPlaceholder, ANON, "A", "B"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-set on an absent target");
    }

    @Test
    @DisplayName("an affine whose modify writes into an absent target fails the modify-absence law")
    void modifyingAffineFailsModifyAbsenceLaw() {
      // Its modify calls the modifier, which is the only path that runs the function
      // assertModifyNoOpWhenAbsent passes to modify.
      Affine<Person, String> modifiesAbsent =
          new Affine<>() {
            @Override
            public Optional<String> getOptional(Person source) {
              return source.nickname();
            }

            @Override
            public Person set(String nickname, Person source) {
              return new Person(source.name(), Optional.of(nickname));
            }

            @Override
            public Person modify(Function<String, String> modifier, Person source) {
              return set(modifier.apply(""), source);
            }
          };

      assertThatThrownBy(() -> AffineLaws.assertModifyNoOpWhenAbsent(modifiesAbsent, ANON, "Ghost"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("modify-absence");
    }

    @Test
    @DisplayName("a set-ignoring lens fails set-get with a counterexample message")
    void brokenLensFailsSetGet() {
      Lens<Person, String> ignoresSet = Lens.of(Person::name, (p, n) -> p);

      assertThatThrownBy(() -> LensLaws.assertSetGet(ignoresSet, ADA, "Grace"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-get")
          .hasMessageContaining("Grace");
    }

    @Test
    @DisplayName("a set-ignoring lens still fails set-get when one value equals the current focus")
    void brokenLensFailsAggregateWithCurrentFocus() {
      Lens<Person, String> ignoresSet = Lens.of(Person::name, (p, n) -> p);

      assertThatThrownBy(() -> LensLaws.assertLensLaws(ignoresSet, ADA, "Ada", "Grace"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-get")
          .hasMessageContaining("Grace");
    }

    @Test
    @DisplayName("a counting lens fails set-set in either argument order")
    void countingLensFailsSetSetInEitherOrder() {
      record CountedFlag(boolean on, int writes) {}

      Lens<CountedFlag, Boolean> counting =
          Lens.of(
              CountedFlag::on,
              (flag, value) ->
                  value == flag.on() ? flag : new CountedFlag(value, flag.writes() + 1));
      CountedFlag start = new CountedFlag(true, 0);

      assertThatThrownBy(() -> LensLaws.assertLensLaws(counting, start, true, false))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-set");
      assertThatThrownBy(() -> LensLaws.assertLensLaws(counting, start, false, true))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-set");
    }

    @Test
    @DisplayName("a counting affine fails set-set in either argument order")
    void countingAffineFailsSetSetInEitherOrder() {
      record Holder(Optional<String> nickname, int writes) {}

      Affine<Holder, String> counting =
          Affine.of(
              Holder::nickname,
              (h, n) ->
                  h.nickname().isEmpty() || h.nickname().get().equals(n)
                      ? h
                      : new Holder(Optional.of(n), h.writes() + 1));
      Holder present = new Holder(Optional.of("Countess"), 0);
      Holder absent = new Holder(Optional.empty(), 0);

      assertThatThrownBy(
              () -> AffineLaws.assertAffineLaws(counting, present, absent, "Countess", "Lady"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-set");
      assertThatThrownBy(
              () -> AffineLaws.assertAffineLaws(counting, present, absent, "Lady", "Countess"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-set");
    }

    @Test
    @DisplayName(
        "a set-ignoring affine still fails set-get when one value equals the present focus")
    void brokenAffineFailsAggregateWithCurrentFocus() {
      Affine<Person, String> ignoresSet = Affine.of(Person::nickname, (p, n) -> p);

      assertThatThrownBy(
              () -> AffineLaws.assertAffineLaws(ignoresSet, ADA, ANON, "Countess", "Lady"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("set-get")
          .hasMessageContaining("Lady");
    }

    @Test
    @DisplayName("a normalising iso fails the source round trip")
    void normalisingIsoFailsRoundTrip() {
      Iso<String, String> trimming = Iso.of(String::trim, s -> s);

      assertThatThrownBy(() -> IsoLaws.assertGetReverseGet(trimming, "  padded  "))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("get-reverseGet");
    }

    @Test
    @DisplayName("a prism that normalises on build fails match-build")
    void normalisingPrismFailsMatchBuild() {
      Prism<String, Integer> zeroPadded =
          Prism.of(
              s -> {
                try {
                  return Optional.of(Integer.parseInt(s));
                } catch (NumberFormatException e) {
                  return Optional.empty();
                }
              },
              i -> String.format("%03d", i));

      assertThatThrownBy(() -> PrismLaws.assertMatchBuild(zeroPadded, "42"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("match-build");
    }

    @Test
    @DisplayName("a normalising ValidatedPrism build fails the section law")
    void normalisingValidatedPrismFailsBuildParse() {
      org.higherkindedj.optics.validated.ValidatedPrism<String, Integer> zeroPadding =
          org.higherkindedj.optics.validated.ValidatedPrism.of(
              s -> {
                try {
                  return org.higherkindedj.hkt.validated.Validated.validNel(Integer.parseInt(s));
                } catch (NumberFormatException e) {
                  return org.higherkindedj.hkt.validated.Validated.invalidNel(
                      org.higherkindedj.hkt.validated.FieldError.of("not a number"));
                }
              },
              i -> String.format("%03d", i));

      ValidatedPrismLaws.assertParseBuild(zeroPadding, 42);
      assertThatThrownBy(() -> ValidatedPrismLaws.assertBuildParse(zeroPadding, "42"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("build-parse");
      assertThatThrownBy(() -> ValidatedPrismLaws.assertNoParse(zeroPadding, "42"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("no-parse");
      assertThatThrownBy(
              () -> ValidatedPrismLaws.assertValidatedPrismLaws(zeroPadding, "nope", "nope"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("DISTINCT");
      assertThatThrownBy(
              () -> ValidatedPrismLaws.assertValidatedPrismLaws(zeroPadding, "nope", "also-nope"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("PARSING");
    }

    @Test
    @DisplayName("guard rails reject vacuous fixtures")
    void guardRailsRejectVacuousFixtures() {
      assertThatThrownBy(() -> LensLaws.assertLensLaws(NAME, ADA, "Same", "Same"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("DISTINCT");
      assertThatThrownBy(() -> AffineLaws.assertAffineLaws(NICKNAME, ADA, ANON, "Same", "Same"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("DISTINCT");
      assertThatThrownBy(() -> PrismLaws.assertMatchBuild(PARSE_INT, "nope"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("MATCHING");
    }

    @Test
    @DisplayName("a traversal whose modify disagrees with modifyF fails modify consistency")
    void disagreeingTraversalFailsModifyConsistency() {
      Traversal<List<String>, String> delegate = Traversals.forList();
      Traversal<List<String>, String> inconsistent =
          new Traversal<>() {
            @Override
            public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<String>> modifyF(
                Function<String, Kind<F, String>> f,
                List<String> source,
                Applicative<F> applicative) {
              return delegate.modifyF(f, source, applicative);
            }

            @Override
            public List<String> modify(Function<String, String> f, List<String> source) {
              return source;
            }
          };

      assertThatThrownBy(
              () ->
                  TraversalLaws.assertModifyConsistentWithModifyF(
                      inconsistent, List.of("a", "b"), String::toUpperCase))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("modify consistency");
      assertThatThrownBy(
              () ->
                  TraversalLaws.assertTraversalLaws(
                      inconsistent, List.of("a", "b"), String::toUpperCase, s -> s + "!"))
          .isInstanceOf(AssertionError.class)
          .hasMessageContaining("modify consistency");
    }
  }
}
