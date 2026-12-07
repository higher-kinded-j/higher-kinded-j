// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.openapi;

import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.media.Schema;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the schemas this module writes, in the form of the document's OpenAPI version.
 *
 * <p>OpenAPI 3.0 names a schema's type in {@code type}; swagger-core writes a 3.1 document from
 * {@code types} and ignores {@code type}, so every typed schema sets both.
 *
 * @param specVersion the document's OpenAPI version
 */
record Schemas(SpecVersion specVersion) {

  /** Returns whether the document is OpenAPI 3.1. */
  boolean openapi31() {
    return specVersion == SpecVersion.V31;
  }

  /** Returns an empty schema, which allows any value. */
  Schema<Object> any() {
    return new Schema<>(specVersion());
  }

  /** Returns a schema of the given JSON type. */
  Schema<Object> typed(String type) {
    Schema<Object> schema = any();
    schema.setType(type);
    if (openapi31()) {
      schema.addType(type);
    }
    return schema;
  }

  /** Returns a string schema. */
  Schema<Object> string() {
    return typed("string");
  }

  /** Returns a boolean schema that allows only {@code value}, a tag that tells the shapes apart. */
  Schema<Object> booleanTag(boolean value) {
    Schema<Object> schema = typed("boolean");
    schema.setEnum(new ArrayList<>(List.of(value)));
    return schema;
  }

  /** Returns a string schema that allows only {@code value}, a tag that tells the shapes apart. */
  Schema<Object> stringTag(String value) {
    Schema<Object> schema = string();
    schema.setEnum(new ArrayList<>(List.of(value)));
    return schema;
  }

  /** Returns an array schema of {@code items}. */
  Schema<Object> arrayOf(Schema<?> items) {
    Schema<Object> schema = typed("array");
    schema.setItems(items);
    return schema;
  }

  /**
   * Returns an object schema with the given properties, every one of them required, in order.
   *
   * @param properties the property names and schemas, in the order the JSON writes them
   * @return the schema
   */
  Schema<Object> object(Map<String, Schema<?>> properties) {
    Schema<Object> schema = typed("object");
    schema.setProperties(new LinkedHashMap<>(properties));
    schema.setRequired(new ArrayList<>(properties.keySet()));
    return schema;
  }

  /**
   * Returns the schema that allows any of {@code alternatives}, or the one alone. For alternatives
   * that nothing tells apart, such as the variants of a sealed error type, whose object schemas a
   * body can match several of, where {@link #oneOf} would demand exactly one.
   */
  Schema<?> anyOf(List<? extends Schema<?>> alternatives) {
    if (alternatives.size() == 1) {
      return alternatives.getFirst();
    }
    Schema<Object> schema = any();
    schema.setAnyOf(new ArrayList<>(alternatives));
    return schema;
  }

  /**
   * Returns {@code schema}, or a copy listing its alternatives with {@code anyOf} when it lists
   * them with an untagged {@code oneOf}, as springdoc lists a sealed type's variants: nothing in a
   * variant's JSON names it, so a body can match several. The schema itself, which springdoc may
   * have cached and shared, is left as it is.
   */
  Schema<?> untaggedAsAnyOf(Schema<?> schema) {
    return schema.getOneOf() != null && schema.getDiscriminator() == null
        ? anyOf(schema.getOneOf().stream().map(alternative -> (Schema<?>) alternative).toList())
        : schema;
  }

  /**
   * Returns the schema that allows exactly one of {@code alternatives}, or the one alone. For
   * shapes a tag tells apart, such as the two of an {@code Either}.
   */
  Schema<?> oneOf(List<? extends Schema<?>> alternatives) {
    if (alternatives.size() == 1) {
      return alternatives.getFirst();
    }
    Schema<Object> schema = any();
    schema.setOneOf(new ArrayList<>(alternatives));
    return schema;
  }

  /** Returns the schema of JSON {@code null}, as {@code Unit} is written. */
  Schema<Object> jsonNull() {
    Schema<Object> schema = any();
    if (openapi31()) {
      schema.addType("null");
    } else {
      schema.setNullable(true);
    }
    schema.setDescription("Always null");
    return schema;
  }
}
