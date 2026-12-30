// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.annotations;

/**
 * Marker interface for optics specification interfaces.
 *
 * <p>Extend this interface to define custom optics for an external type {@code S}. The processor
 * will analyse abstract methods and generate implementations based on their return types and
 * annotations, those the spec declares and those it inherits.
 *
 * <h2>Generated Class Naming</h2>
 *
 * <p>The generated class name is derived from the spec interface name:
 *
 * <ul>
 *   <li>If the interface name ends with "Spec", that suffix is removed (e.g., {@code
 *       CustomerOpticsSpec} → {@code CustomerOptics})
 *   <li>Otherwise, or where what is left cannot name a class, "Impl" is appended (e.g., {@code
 *       CustomerOptics} → {@code CustomerOpticsImpl}, {@code Spec} → {@code SpecImpl})
 * </ul>
 *
 * <p><strong>Recommended convention:</strong> Name your spec interface with a "Spec" suffix for
 * cleaner generated class names.
 *
 * <h2>Method Annotations</h2>
 *
 * <p>Abstract methods must return an optic type ({@code Lens}, {@code Prism}, {@code Traversal},
 * etc.) and be annotated with a copy strategy or matching annotation:
 *
 * <ul>
 *   <li>{@link ViaBuilder} - use builder pattern
 *   <li>{@link Wither} - use wither methods
 *   <li>{@link ViaConstructor} - use all-args constructor
 *   <li>{@link ViaCopyAndSet} - use copy constructor and setter
 *   <li>{@link InstanceOf} - type-based prism matching
 *   <li>{@link MatchWhen} - predicate-based prism matching
 *   <li>{@link TraverseWith} - explicit traversal specification
 *   <li>{@link ThroughField} - field-based traversal
 * </ul>
 *
 * <h2>Composition</h2>
 *
 * <p>A spec interface declares primitives only. A {@code default} method is rejected at the
 * declaration: annotation processing cannot read a method body, so the generated class could only
 * carry a stub that throws. Composed optics belong in a {@code static} method on the interface, or
 * in an ordinary utility class; either one calls the generated statics.
 *
 * <p>Example:
 *
 * <pre>{@code
 * @ImportOptics
 * public interface CustomerOpticsSpec extends OpticsSpec<Customer> {
 *
 *     @ViaBuilder
 *     Lens<Customer, String> name();
 *
 *     @ViaBuilder
 *     Lens<Customer, EmailAddress> email();
 *
 *     // Composition lives in a static method, referring to the generated class by name
 *     static Lens<Customer, String> firstName() {
 *         return CustomerOptics.name().andThen(
 *             Lens.of(
 *                 n -> n.split(" ")[0],
 *                 (n, first) -> first + n.substring(n.indexOf(" "))
 *             )
 *         );
 *     }
 * }
 * }</pre>
 *
 * <p>The processor generates a static utility class from the abstract methods (note: "Spec" suffix
 * removed):
 *
 * <pre>{@code
 * // Generated from CustomerOpticsSpec
 * public final class CustomerOptics {
 *     private CustomerOptics() {}
 *     public static Lens<Customer, String> name() { ... }
 *     public static Lens<Customer, EmailAddress> email() { ... }
 * }
 * }</pre>
 *
 * <h2>Sharing Optics</h2>
 *
 * <p>A spec also generates the optics it inherits from the interfaces it extends, and may reach
 * {@code OpticsSpec<S>} through one of them. An optic several external types share is then declared
 * once, on a generic interface each spec extends for its own source type:
 *
 * <pre>{@code
 * public interface Named<S> {
 *     @ViaBuilder
 *     Lens<S, String> name();
 * }
 *
 * @ImportOptics
 * public interface CustomerOpticsSpec extends OpticsSpec<Customer>, Named<Customer> {}
 *
 * @ImportOptics
 * public interface SupplierOpticsSpec extends OpticsSpec<Supplier>, Named<Supplier> {}
 * }</pre>
 *
 * <p>An optic the spec declares replaces one it inherits under the same name. Two interfaces that
 * declare an optic with the same type and the same strategy or hint annotations declare it once;
 * where they differ and neither extends the other, the spec has to declare it, or one is to be
 * renamed where no one method could return both types. An inherited {@code default} optic is
 * rejected, as the spec's own is. What is wrong with an inherited optic is reported at the spec.
 *
 * <h2>Type Parameters</h2>
 *
 * <p>Each generated method declares the type parameters its own source and focus types reach, so a
 * spec parameter neither reaches is dropped, and one only the focus reaches is kept: {@code
 * interface ShapeOpticsSpec<T> extends OpticsSpec<Shape>} declaring {@code Prism<Shape, Circle<T>>
 * circle()} generates {@code static <T> Prism<Shape, Circle<T>> circle()} over a source type with
 * no parameters of its own. An optic method may not declare parameters of its own.
 *
 * <p>{@code S} names one class, record or interface. It is read for its members and rebuilt through
 * a constructor, wither or setter, so a type parameter of the spec interface itself, {@code
 * interface BoxOpticsSpec<S extends Box> extends OpticsSpec<S>}, has nothing to generate from and
 * is rejected. A source type that is itself generic is supported, and the spec names its own type
 * parameters: {@code interface BoxOpticsSpec<U> extends OpticsSpec<Box<U>>} generates {@code static
 * <U> Lens<Box<U>, U> value()}, while {@code OpticsSpec<Box<String>>} generates a method with no
 * type parameters at all.
 *
 * @param <S> the source type to create optics for; one class, record or interface
 * @see ImportOptics
 * @see ViaBuilder
 * @see Wither
 * @see ViaConstructor
 */
public interface OpticsSpec<S> {
  // Marker interface only - allows processor to extract S via type argument
}
