// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;

/**
 * Reads the types swagger-core hands a model converter as Spring {@link ResolvableType}s.
 *
 * <p>A top-level type arrives as a {@code java.lang.reflect.Type}. A bean property's type arrives
 * as a Jackson {@code JavaType}, which also implements {@code Type} but is none of its reflective
 * kinds. swagger-core 2 uses Jackson 2's {@code JavaType} and swagger-core 3 uses Jackson 3's, so
 * this class reads one through the three methods both versions share, {@code getRawClass()}, {@code
 * containedTypeCount()} and {@code containedType(int)}, rather than compiling against either.
 */
final class Types {

  private static final ClassValue<Optional<JavaTypeReader>> READERS =
      new ClassValue<>() {
        @Override
        protected Optional<JavaTypeReader> computeValue(Class<?> type) {
          return JavaTypeReader.of(type);
        }
      };

  private Types() {
    throw new UnsupportedOperationException("Utility class");
  }

  /**
   * Returns the type as a {@link ResolvableType}, or {@link ResolvableType#NONE} when it is neither
   * a reflective type nor a Jackson {@code JavaType}.
   *
   * @param type the type swagger-core passed
   * @return the resolvable type
   */
  static ResolvableType resolvable(Type type) {
    if (type instanceof Class<?>
        || type instanceof ParameterizedType
        || type instanceof GenericArrayType
        || type instanceof TypeVariable<?>
        || type instanceof WildcardType) {
      return ResolvableType.forType(type);
    }
    return READERS
        .get(type.getClass())
        .map(reader -> reader.read(type))
        .orElse(ResolvableType.NONE);
  }

  /**
   * Returns the type with every type variable replaced by what it resolves to, as a reflective type
   * swagger-core can read without the {@link ResolvableType} that resolved it.
   *
   * <p>A {@code ResolvableType} built for a method of a generic controller, or reached through
   * {@link ResolvableType#as}, keeps the declared variable in {@link ResolvableType#getType()},
   * such as the {@code T} of {@code EitherPath<E, T>}; only its {@code resolve()} knows the class.
   * A variable that resolves to nothing becomes {@code Object}.
   *
   * @param type the resolvable type
   * @return the concrete type
   */
  static Type concrete(ResolvableType type) {
    return concrete(type, Set.<Type>of());
  }

  /** How deep type arguments are made concrete before the rest are read as their raw classes. */
  private static final int MAX_DEPTH = 16;

  /**
   * Makes {@code type} concrete, stopping at a type variable or wildcard already being expanded: an
   * F-bounded variable, such as the {@code E} of {@code Enum<E extends Enum<E>>} or the {@code T}
   * of {@code T extends Comparable<? super T>}, resolves to a bound that names it again, and
   * becomes its raw class there. A depth limit ends any other cycle.
   */
  private static Type concrete(ResolvableType type, Set<Type> expanding) {
    if (type.isArray()) {
      Type component = concrete(type.getComponentType(), expanding);
      return component instanceof Class<?> raw ? raw.arrayType() : new ArrayOf(component);
    }
    Class<?> raw = type.resolve();
    if (raw == null) {
      return Object.class;
    }
    if (raw.getTypeParameters().length == 0 || expanding.size() >= MAX_DEPTH) {
      return raw;
    }
    Set<Type> deeper = expanding;
    if (type.getType() instanceof TypeVariable<?> || type.getType() instanceof WildcardType) {
      if (expanding.contains(type.getType())) {
        return raw;
      }
      deeper = new HashSet<>(expanding);
      deeper.add(type.getType());
    }
    ResolvableType[] arguments = new ResolvableType[raw.getTypeParameters().length];
    for (int i = 0; i < arguments.length; i++) {
      arguments[i] = ResolvableType.forType(concrete(type.getGeneric(i), deeper));
    }
    return ResolvableType.forClassWithGenerics(raw, arguments).getType();
  }

  /**
   * Returns {@code subclass} with the type arguments {@code declared} gives it through the
   * supertypes between them: the {@code Bad<T>} that a sealed {@code Problem<T>} permits is {@code
   * Bad<String>} when {@code declared} is {@code Problem<String>}. A type variable of {@code
   * subclass} that {@code declared} does not fix is left as it is, and resolves to its bound; when
   * {@code declared} leaves an argument open, or fixes none, {@code subclass} is read as its class.
   *
   * @param declared the declared type, a supertype of {@code subclass}
   * @param subclass the class a value of {@code declared} may have
   * @return {@code subclass}, its type arguments resolved where {@code declared} gives them
   */
  static ResolvableType asSubtype(ResolvableType declared, Class<?> subclass) {
    Class<?> supertype = declared.toClass();
    if (subclass == supertype) {
      return declared;
    }
    TypeVariable<?>[] parameters = subclass.getTypeParameters();
    ResolvableType open = ResolvableType.forClass(subclass);
    if (parameters.length == 0 || declared.hasUnresolvableGenerics()) {
      return open;
    }
    // The declared arguments, keyed by the supertype's variables, then each step down's
    Map<TypeVariable<?>, ResolvableType> bound = new HashMap<>();
    TypeVariable<?>[] above = supertype.getTypeParameters();
    for (int i = 0; i < above.length; i++) {
      bound.put(above[i], declared.getGeneric(i));
    }
    for (Type step : stepsDown(subclass, supertype).orElse(List.of())) {
      Map<TypeVariable<?>, ResolvableType> below = new HashMap<>();
      if (step instanceof ParameterizedType parameterised) {
        Type[] arguments = parameterised.getActualTypeArguments();
        TypeVariable<?>[] variables = ((Class<?>) parameterised.getRawType()).getTypeParameters();
        for (int i = 0; i < arguments.length; i++) {
          bind(arguments[i], bound.get(variables[i]), below, 0);
        }
      }
      bound = below;
    }
    ResolvableType[] arguments = new ResolvableType[parameters.length];
    boolean fixed = false;
    for (int i = 0; i < parameters.length; i++) {
      ResolvableType argument = bound.get(parameters[i]);
      fixed |= argument != null;
      arguments[i] = argument == null ? open.getGeneric(i) : argument;
    }
    return fixed ? ResolvableType.forClassWithGenerics(subclass, arguments) : open;
  }

  /**
   * Returns the generic supertypes from {@code supertype} down to {@code type}: first the one that
   * names {@code supertype}, last the one {@code type} itself extends, each written in the type
   * variables of the class that extends it. Empty when {@code type} does not extend {@code
   * supertype}.
   */
  private static Optional<List<Type>> stepsDown(Class<?> type, Class<?> supertype) {
    List<Type> direct = new ArrayList<>(List.of(type.getGenericInterfaces()));
    if (type.getGenericSuperclass() != null) {
      direct.add(type.getGenericSuperclass());
    }
    for (Type step : direct) {
      Class<?> raw =
          step instanceof ParameterizedType parameterised
              ? (Class<?>) parameterised.getRawType()
              : (Class<?>) step;
      if (raw == supertype) {
        return Optional.of(List.of(step));
      }
      if (supertype.isAssignableFrom(raw)) {
        Optional<List<Type>> above = stepsDown(raw, supertype);
        if (above.isPresent()) {
          List<Type> steps = new ArrayList<>(above.get());
          steps.add(step);
          return Optional.of(steps);
        }
      }
    }
    return Optional.empty();
  }

  /**
   * Matches the type a class writes, in its own variables, against the type it stands for, binding
   * each variable to the part of {@code actual} at its place.
   */
  private static void bind(
      Type written,
      @Nullable ResolvableType actual,
      Map<TypeVariable<?>, ResolvableType> bound,
      int depth) {
    if (actual == null || actual == ResolvableType.NONE || depth >= MAX_DEPTH) {
      return;
    }
    switch (written) {
      case TypeVariable<?> variable -> bound.putIfAbsent(variable, actual);
      case ParameterizedType parameterised -> {
        Type[] arguments = parameterised.getActualTypeArguments();
        ResolvableType same = actual.as((Class<?>) parameterised.getRawType());
        for (int i = 0; i < arguments.length && same != ResolvableType.NONE; i++) {
          bind(arguments[i], same.getGeneric(i), bound, depth + 1);
        }
      }
      case GenericArrayType array when actual.isArray() ->
          bind(array.getGenericComponentType(), actual.getComponentType(), bound, depth + 1);
      default -> {
        // A class fixes nothing, and a wildcard does not say which type it stands for
      }
    }
  }

  /**
   * An array of a parameterised type, such as {@code Box<String>[]}, which no class spells. Equal
   * to any {@link GenericArrayType} with an equal component, as the JDK's own is.
   */
  private record ArrayOf(Type component) implements GenericArrayType {
    @Override
    public Type getGenericComponentType() {
      return component;
    }

    @Override
    public String getTypeName() {
      return component.getTypeName() + "[]";
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof GenericArrayType array
          && component.equals(array.getGenericComponentType());
    }

    @Override
    public int hashCode() {
      return component.hashCode();
    }

    @Override
    public String toString() {
      return getTypeName();
    }
  }

  /** The three {@code JavaType} methods a reader needs, found on the type's runtime class. */
  private record JavaTypeReader(
      MethodHandle rawClass,
      MethodHandle containedTypeCount,
      MethodHandle containedType,
      MethodHandle contentType) {

    private static final MethodType RAW_CLASS = MethodType.methodType(Class.class, Object.class);
    private static final MethodType COUNT = MethodType.methodType(int.class, Object.class);
    private static final MethodType CONTAINED =
        MethodType.methodType(Object.class, Object.class, int.class);
    private static final MethodType CONTENT = MethodType.methodType(Object.class, Object.class);

    static Optional<JavaTypeReader> of(Class<?> type) {
      MethodHandles.Lookup lookup = MethodHandles.publicLookup();
      try {
        return Optional.of(
            new JavaTypeReader(
                lookup.unreflect(type.getMethod("getRawClass")).asType(RAW_CLASS),
                lookup.unreflect(type.getMethod("containedTypeCount")).asType(COUNT),
                lookup.unreflect(type.getMethod("containedType", int.class)).asType(CONTAINED),
                lookup.unreflect(type.getMethod("getContentType")).asType(CONTENT)));
      } catch (NoSuchMethodException | IllegalAccessException | RuntimeException e) {
        // Not a JavaType, or one whose methods cannot be reached: the type is left unread
        return Optional.empty();
      }
    }

    ResolvableType read(Object javaType) {
      try {
        Class<?> raw = (Class<?>) rawClass.invokeExact(javaType);
        if (raw.isArray()) {
          // An array type holds its element as its content, not as a type parameter
          Object content = contentType.invokeExact(javaType);
          ResolvableType component =
              content instanceof Type contentType ? resolvable(contentType) : ResolvableType.NONE;
          return component == ResolvableType.NONE
              ? ResolvableType.forClass(raw)
              : ResolvableType.forArrayComponent(component);
        }
        int count = (int) containedTypeCount.invokeExact(javaType);
        if (count == 0 || count != raw.getTypeParameters().length) {
          return ResolvableType.forClass(raw);
        }
        ResolvableType[] arguments = new ResolvableType[count];
        for (int i = 0; i < count; i++) {
          Object argument = containedType.invokeExact(javaType, i);
          ResolvableType read =
              argument instanceof Type argumentType
                  ? resolvable(argumentType)
                  : ResolvableType.NONE;
          arguments[i] = read == ResolvableType.NONE ? ResolvableType.forClass(Object.class) : read;
        }
        return ResolvableType.forClassWithGenerics(raw, arguments);
      } catch (Error e) {
        throw e;
      } catch (Throwable e) {
        return ResolvableType.NONE;
      }
    }
  }
}
