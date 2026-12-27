// Fixture for hkj-book/src/tutorials/effect/effect_cheatsheet.md
//
// The cheatsheet is mostly notation; the block that is code declares a service the path bridge
// generates from. Its types are declared here.
//
// NOTE: imports in a fixture serve the snippets it is spliced into. Spotless excludes
// src/test/resources/fixtures so an "unused import" cleanup cannot break fixtures
// (see build.gradle.kts).

import java.util.Optional;
import org.higherkindedj.hkt.effect.annotation.GeneratePathBridge;
import org.higherkindedj.hkt.effect.annotation.PathVia;
import org.higherkindedj.hkt.either.Either;

record User(Long id, String name) {}

record CreateUserRequest(String name) {}

record AppError(String message) {}
