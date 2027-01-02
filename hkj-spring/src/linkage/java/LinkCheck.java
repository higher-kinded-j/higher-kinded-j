// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks references in the published bytecode without loading or initialising application classes.
 */
public final class LinkCheck {
  private static final List<String> PREFIXES =
      List.of(
          "org/springframework/",
          "tools/jackson/",
          "com/fasterxml/jackson/",
          "jakarta/",
          "io/micrometer/");

  private final Map<String, Optional<ClassModel>> classes = new HashMap<>();
  private final Set<String> missing = new TreeSet<>();
  private int checked;

  public static void main(String[] args) throws IOException {
    LinkCheck check = new LinkCheck();
    for (String dir : args) {
      try (var files = Files.walk(Path.of(dir))) {
        for (Path file : files.filter(p -> p.toString().endsWith(".class")).toList()) {
          check.inspect(ClassFile.of().parse(file));
        }
      }
    }
    System.out.println(
        "References checked: " + check.checked + ", unresolved: " + check.missing.size());
    if (check.checked == 0) throw new IllegalStateException("No Spring runtime references found");
    if (!check.missing.isEmpty()) {
      check.missing.forEach(System.err::println);
      System.exit(1);
    }
  }

  private void inspect(ClassModel source) throws IOException {
    String caller = source.thisClass().asInternalName();
    for (PoolEntry entry : source.constantPool()) {
      if (entry instanceof MemberRefEntry member) {
        String owner = member.owner().asInternalName();
        if (!matches(owner)) continue;
        checked++;
        String name = member.nameAndType().name().stringValue();
        String descriptor = member.nameAndType().type().stringValue();
        if (!resolves(owner, name, descriptor, member.tag() == PoolEntry.TAG_FIELDREF)) {
          missing.add(caller + " -> " + owner + "." + name + descriptor);
        }
      } else if (entry instanceof ClassEntry type) {
        var component = type.asSymbol();
        while (component.isArray()) component = component.componentType();
        if (component.isPrimitive()) continue;
        String name = component.descriptorString();
        name = name.substring(1, name.length() - 1);
        if (!matches(name)) continue;
        checked++;
        if (lookup(name).isEmpty()) missing.add(caller + " -> class " + name);
      }
    }
  }

  private static boolean matches(String name) {
    return PREFIXES.stream().anyMatch(name::startsWith);
  }

  // The checker runs with only its own classes, the floor dependencies and the JDK.
  private Optional<ClassModel> lookup(String name) throws IOException {
    var cached = classes.get(name);
    if (cached != null) return cached;
    try (var stream = ClassLoader.getSystemResourceAsStream(name + ".class")) {
      Optional<ClassModel> model =
          stream == null
              ? Optional.empty()
              : Optional.of(ClassFile.of().parse(stream.readAllBytes()));
      classes.put(name, model);
      return model;
    }
  }

  private boolean resolves(String owner, String name, String descriptor, boolean field)
      throws IOException {
    var candidate = lookup(owner);
    if (candidate.isEmpty()) return false;
    ClassModel model = candidate.get();
    boolean declared =
        field
            ? model.fields().stream()
                .anyMatch(
                    f -> f.fieldName().equalsString(name) && f.fieldType().equalsString(descriptor))
            : model.methods().stream()
                .anyMatch(
                    m ->
                        m.methodName().equalsString(name)
                            && m.methodType().equalsString(descriptor));
    if (declared || name.equals("<init>")) return declared;
    if (model.superclass().isPresent()
        && resolves(model.superclass().get().asInternalName(), name, descriptor, field))
      return true;
    for (ClassEntry parent : model.interfaces()) {
      if (resolves(parent.asInternalName(), name, descriptor, field)) return true;
    }
    return false;
  }
}
