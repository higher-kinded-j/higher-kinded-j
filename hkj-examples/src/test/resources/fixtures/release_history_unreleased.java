// Fixture for hkj-book/src/release-history/unreleased.md
//
// The page opens with the "Coming in 0.7.0" band, whose lead card quotes the signature of a
// controller method that the OpenAPI module documents. Only the names that signature uses are
// declared here, with the shapes the OpenAPI Documents page gives them.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import org.higherkindedj.hkt.either.Either;
import org.springframework.web.bind.annotation.PathVariable;

sealed interface DomainError permits UserNotFoundError {}

record UserNotFoundError(String userId) implements DomainError {}

record User(String id, String email) {}
