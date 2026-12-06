    // Enums come first: a constant with a class body makes its enum implicitly sealed
    if (sumTypeElement.getKind() == ElementKind.ENUM) {
      for (VariableElement enumConstant : SubtypePrismGenerator.enumConstantsOf(sumTypeElement)) {
        prismsClassBuilder.addMethod(
            SubtypePrismGenerator.enumConstantPrismMethodFor(
                processingEnv.getElementUtils(), sumTypeElement, enumConstant));
      }
    }
    // Handle Sealed Interfaces
    else if (sumTypeElement.getModifiers().contains(Modifier.SEALED)) {
      for (var permittedSubclass : sumTypeElement.getPermittedSubclasses()) {
        var subtypeElement =
            (TypeElement) processingEnv.getTypeUtils().asElement(permittedSubclass);
        MethodSpec prism =
            SubtypePrismGenerator.prismMethodFor(
                processingEnv.getElementUtils(),
                processingEnv.getMessager(),
                "@GeneratePrisms",
                sumTypeElement,
                subtypeElement,
                packageName);
        if (prism != null) {
          prismsClassBuilder.addMethod(prism);
        }
      }
    }
