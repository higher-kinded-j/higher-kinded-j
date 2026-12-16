This is a Gradle project that uses the Higher-Kinded-J library, version @HKJ_VERSION@, through its Gradle plugin.

`CustomerDto` is a customer as a client sends it, every field a string, and `Customer` is the domain's record. Write a Higher-Kinded-J `@GenerateMapping` spec between them, an interface named `CustomerMapping` in the package `com.example.customers`, so that the class the annotation processor generates for it, `CustomerMappingImpl`, offers:

- `CustomerMappingImpl.INSTANCE.parse(dto)`, which gives the `Customer`, or else every bad field of the DTO at once, each error located by the name of its field;
- `CustomerMappingImpl.INSTANCE.build(customer)`, which gives the `CustomerDto` back.

A field is bad when it is null, or:

- `id` is not a UUID;
- `email` has no `@` in it;
- `age` is not a whole number from 18 to 130;
- `tier` is not the name of a `Tier` constant, such as `GOLD`.

`build` writes the id as `UUID.toString()` does, the age in decimal digits and the tier as its constant's name, so that parsing what `build` gives returns the same customer.
